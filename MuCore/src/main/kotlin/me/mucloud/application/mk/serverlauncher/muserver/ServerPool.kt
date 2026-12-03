package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.reflect.TypeToken
import me.mucloud.application.mk.serverlauncher.MuCoreMini
import me.mucloud.application.mk.serverlauncher.MuCoreMini.gson
import me.mucloud.application.mk.serverlauncher.mucore.MuResult
import me.mucloud.application.mk.serverlauncher.mucore.MuStateResult
import me.mucloud.application.mk.serverlauncher.mucore.MuUtils.any
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.info
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.warn
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.UNKNOWN
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.PAPER
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.LEAVES
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.FOLIA
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.VANILLA
import java.io.File
import java.io.FileReader
import java.nio.charset.StandardCharsets
import java.util.*

object ServerPool {

    private const val LOG_PREFIX = "MuServer.Pool"

    private val ServerTypePool = mutableListOf<MCJEServerType>()
    private val Pool = mutableListOf<MCJEServer>()

    init{
        if(!MuCoreMini.getMuCoreConfig().getServerFolder().exists()){
            MuCoreMini.getMuCoreConfig().getServerFolder().mkdir()
        }

        regType(UNKNOWN)
        regType(PAPER)
        regType(LEAVES)
        regType(FOLIA)
        regType(VANILLA)
    }

    fun importMuServer(ms: MCJEServer): MuStateResult{
        val callback = validate(ms)
        if(!callback.isOk) return MuStateResult(false, "MCJEServer is invalid: ${callback.msg}")
        Pool.add(ms)
        return MuStateResult.OK
    }

    /**
     * 创建进度快照。
     *
     * 部署在后台线程里跑，前端拿 `msid` 轮询 `GET /api/v1/server/createProgress/{msid}`，
     * 拿到 `{percent, stage, error}`：`stage` 是阶段名（accepted / preparing / downloading /
     * installing / saving / done / error），`error` 只在失败时非空。
     *
     * @param percent 0 - 100
     * @param stage 阶段名，前端按它映射 Stepper 的步数
     * @param error 失败原因，成功时为 null
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    data class MuCreateProgress(val percent: Int, val stage: String, val error: String? = null)

    private val createProgress = java.util.concurrent.ConcurrentHashMap<String, MuCreateProgress>()

    fun getCreateProgress(msid: String): MuCreateProgress? = createProgress[msid]

    private fun reportProgress(msid: String, percent: Int, stage: String, error: String? = null) {
        createProgress[msid] = MuCreateProgress(percent, stage, error)
    }

    /**
     * 注册并部署。
     *
     * 部署要下载核心（几十兆），同步跑会把 HTTP 请求挂到超时、也把调用方锁住；
     * 改成后台执行，前端拿 msid 轮询 [getCreateProgress] 看阶段。
     */
    fun regMuServer(ms: MCJEServer): MuStateResult{
        val callback = importMuServer(ms)
        if(!callback.isOk) return MuStateResult(false, "MCJEServer is invalid: ${callback.msg}")

        val msid = ms.msi.msid
        reportProgress(msid, 5, "accepted")
        java.util.concurrent.CompletableFuture.runAsync {
            runCatching {
                ms.deploy { percent, stage -> reportProgress(msid, percent, stage) }
                // 先落状态再写盘：反过来的话文件里存的还是 CREATING
                ms.markDeployed()
                ms.save()
                reportProgress(msid, 100, "done")
            }.onFailure { e ->
                warn(LOG_PREFIX, "Deploy $msid failed: ${e.message}")
                ms.markDeployFailed()
                reportProgress(msid, 100, "error", e.message ?: e::class.java.simpleName)
            }
        }
        return MuStateResult.OK
    }

    fun validate(ms: MCJEServer): MuStateResult {
        val msi = ms.msi
        val port = ms.mssc.port
        val hasSameMsid: Boolean = Pool.find { msi.msid == it.msi.msid } != null
        val hasSameName: Boolean = Pool.find { msi.name == it.msi.name } != null
        val hasSameLocation: Boolean = Pool.find { msi.msl == it.msi.msl } != null
        val hasSamePort: Boolean = Pool.find { port == it.mssc.port } != null

        return MuStateResult(
            //He:🤷‍♂️
            !any(hasSameMsid, hasSameName, hasSameLocation, hasSamePort),
            when{
                hasSameMsid -> "Server id has already exists: ${msi.msid}"
                hasSameName -> "Server name has already exists: ${msi.name}"
                hasSameLocation -> "Server location has already exists: ${msi.msl}"
                hasSamePort -> "Port has already exists: ${port}"
                else -> null
            }
        )
    }

    fun delMuServer(msid: String): MuStateResult{
        val callback = getMuServer(msid)
        if(!callback.isOk){
            return MuStateResult(false, "MCJEServer could not removed: $msid")
        }
        val target = callback.value!!
        target.msi.msl.deleteRecursively()
        Pool.remove(target)
        return MuStateResult.OK
    }

    fun removeMuServer(msid: String): MuStateResult{
        val callback = getMuServer(msid)
        if(!callback.isOk){
            return MuStateResult(false, "MCJEServer could not removed: $msid")
        }
        val target = callback.value!!
        File(target.msi.msl, "MK-ServerLauncher.json").deleteRecursively()
        Pool.remove(target)
        return MuStateResult.OK
    }

    fun getMuServer(msid: String): MuResult<MCJEServer>{
        val target = Pool.find { msid == it.msi.msid }
        return if(target == null){
            MuResult(false, null, "MCJEServer not found: $msid")
        }else{
            MuResult(true, target)
        }
    }

    fun getMuServerList(): List<MCJEServer> = Pool

    fun getTotalMuServer(): Int = Pool.size

    fun getOnlineMuServerCount(): Int = Pool.filter { it.mss == ServerStatus.RUNNING }.size

    fun getOfflineMuServerCount(): Int = Pool.filter { it.mss == ServerStatus.STOPPED }.size

    fun getAvailableTypes() = ServerTypePool

    fun scanMuServer(){
        MuCoreMini.getMuCoreConfig().getServerFolder().listFiles().forEach fl@{ f ->
            if(f.isDirectory){
                info(LOG_PREFIX, "Searching Directory >> $f")
                val target = f.listFiles().find { sf -> sf.name == "MK-ServerLauncher.json" }
                if(target == null){
                    warn(LOG_PREFIX, "Skipped")
                }else{
                    info(LOG_PREFIX, "Introspecting Server Description >> $f")
                    Pool.add(gson.fromJson(FileReader(target, StandardCharsets.UTF_8), object: TypeToken<MCJEServer>(){}))
                }
            }
        }
    }

    fun saveServers() = Pool.forEach(MCJEServer::save)

    fun getType(id: String): MuResult<MCJEServerType>{
        val result = ServerTypePool.find { it.id == id } ?: UNKNOWN
        return if(result == UNKNOWN) MuResult(false, UNKNOWN) else MuResult(true, result)
    }

    fun regType(type: MCJEServerType): MuStateResult{
        if (ServerTypePool.contains(type)){
            warn(LOG_PREFIX, "Ambiguous Server Type Detected >> ${type.id}")
            return MuStateResult(false, "Ambiguous Server Type Detected >> ${type.id}")
        }else{
            ServerTypePool.add(type)
            return MuStateResult.OK
        }
    }

    fun randomMSID(): String {
        var rawId: String
        do{
            rawId = UUID.randomUUID().toString().replace("-", "").substring(0, 8)
        }while (getMuServer(rawId).isOk)
        //He:♿
        return rawId
    }
}


