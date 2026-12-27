package me.mucloud.application.mk.serverlauncher.muserver

import me.mucloud.application.mk.serverlauncher.MuCoreMini.gson
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.warn
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.internal.MuMsgErrPacket
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.internal.MuMsgInfoPacket
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.internal.MuMsgOKPacket
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.internal.MuMsgWarnPacket
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.MuServerInfoPacket
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacketFactory.nextCallId
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.MuServerListPacket
import kotlin.random.Random

object MuServerService {

    fun getServerList(): MuPacket = MuServerListPacket(ServerPool.getMuServerList())

    fun getServerInfo(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.getMuServer(msid)
        return if(callback.isOk){
            MuServerInfoPacket(callback.value!!)
        }else{
            MuMsgWarnPacket("Server info could not be registered: ${callback.msg}", cid)
        }
    }

    fun getAvailableServerTypes(cid: Long = Random.nextCallId()): MuPacket{
        // 字段名显式写死：List 里装的是匿名子类，gson 不一定还认 MCJEServerType 上注册的 serializer，
        // 一旦按运行时类型反射出来就变成小写 id / name / desc，前端读 ID / NAME 全空。
        // UNKNOWN 只是 ImportMuServer 判断不出类型时的占位，不该出现在「创建服务器」的选项里。
        val target = ServerPool.getAvailableTypes()
            .filter { it.id != "unknown" }
            .map {
                mapOf("ID" to it.id, "NAME" to it.name, "DESC" to it.desc)
            }
        return MuMsgInfoPacket(gson.toJson(target), cid)
    }

    /** 版本列表走的是外部接口（Mojang / PaperMC / Leaves），缓存一小会儿，别每次切类型都打一遍上游 */
    private const val VERSION_TTL_MS: Long = 5 * 60 * 1000L
    private val versionCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<String>>>()

    /**
     * 某个核心类型当前可用的 Minecraft 版本。
     *
     * 版本列表由 [MCJEServerType.getAvailableVersions] 各自向上游取；这里只管缓存与错误包装，
     * 上游挂了就回一条 WARN/ERR，不让 MuView 那边挂在转圈上。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun getAvailableVersions(typeId: String, cid: Long = Random.nextCallId()): MuPacket{
        val type = ServerPool.getType(typeId)
        if(!type.isOk){
            return MuMsgWarnPacket("Unknown server type: $typeId", cid)
        }

        val now = System.currentTimeMillis()
        versionCache[typeId]?.let { (at, list) ->
            if (now - at < VERSION_TTL_MS) {
                return MuMsgInfoPacket(gson.toJson(list), cid)
            }
        }

        return runCatching { type.value!!.getAvailableVersions() }.fold(
            onSuccess = { list ->
                versionCache[typeId] = now to list
                MuMsgInfoPacket(gson.toJson(list), cid)
            },
            onFailure = { e ->
                // 上游异常详情只写服务端日志，客户端拿概括文案
                warn("MuServer", "Fetch versions of $typeId failed: ${e.message}")
                MuMsgErrPacket("Fetch versions failed", cid)
            },
        )
    }

    /**
     * 创建进度。
     *
     * 部署是后台跑的，前端拿 `msid` 轮询这条：`{percent, stage, error}`。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun getCreateProgress(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val progress = ServerPool.getCreateProgress(msid)
            ?: return MuMsgWarnPacket("No create progress for $msid", cid)
        return MuMsgInfoPacket(gson.toJson(progress), cid)
    }

    /**
     * 修改服务器设置：只在 STOPPED 时允许，端口冲突要排除自己。
     *
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun updateMuServer(
        msid: String,
        next: MCJEServer.StartupConfig,
        env: me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironment,
        cid: Long = Random.nextCallId(),
    ): MuPacket {
        val callback = ServerPool.getMuServer(msid)
        if (!callback.isOk) return MuMsgErrPacket("Server not found: $msid", cid)

        val target = callback.value!!
        if (target.mss != ServerStatus.STOPPED) {
            return MuMsgWarnPacket("Stop the server before changing its settings", cid)
        }

        val portTaken = ServerPool.getMuServerList().any { it.msi.msid != msid && it.mssc.port == next.port }
        if (portTaken) return MuMsgErrPacket("Port has already exists: ${next.port}", cid)

        val result = target.applySettings(next, env)
        return if (result.isOk) {
            MuMsgOKPacket("MuServer Updated", cid)
        } else {
            MuMsgErrPacket("MuServer Update Failed: ${result.msg}", cid)
        }
    }

    fun createMuServer(ms: MCJEServer, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.regMuServer(ms)
        return if(callback.isOk){
            MuMsgOKPacket("MuServer Created", cid)
        }else{
            MuMsgErrPacket("MuServer Create Failed: ${callback.msg}", cid)
        }
    }

    fun importMuServer(ms: MCJEServer, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.importMuServer(ms)
        return if(callback.isOk){
            MuMsgOKPacket("MuServer Imported", cid)
        }else{
            MuMsgErrPacket("MuServer Import Failed: ${callback.msg}", cid)
        }
    }

    /**
     * 取消创建：只对还在 CREATING 的服务器有效，停下后台部署并清掉半截目录。
     *
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun cancelCreateMuServer(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.cancelCreate(msid)
        return if(callback.isOk){
            MuMsgOKPacket("MuServer Creation Cancelled", cid)
        }else{
            MuMsgErrPacket("MuServer Cancel Failed: ${callback.msg}", cid)
        }
    }

    fun deleteMuServer(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.delMuServer(msid)
        return if(callback.isOk){
            MuMsgOKPacket("MuServer Deleted", cid)
        }else{
            MuMsgErrPacket("MuServer Delete Failed: ${callback.msg}", cid)
        }

    }

    fun removeMuServer(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.removeMuServer(msid)
        return if(callback.isOk){
            MuMsgOKPacket("MuServer Removed", cid)
        }else{
            MuMsgErrPacket("MuServer Remove Failed: ${callback.msg}", cid)
        }
    }

    /**
     * 向服务器控制台送一条指令（原样写进 stdin）。
     *
     * 只在 RUNNING / STOPPING 时放行：STARTING 阶段控制台还没接住指令，
     * 送进去只会丢；STOPPED 更没有 stdin。
     *
     * @author Mu_Mu
     */
    fun sendCommand(msid: String, cmd: String, cid: Long = Random.nextCallId()): MuPacket{
        if (cmd.isBlank()) return MuMsgWarnPacket("Command is empty", cid)

        val callback = ServerPool.getMuServer(msid)
        if (!callback.isOk) return MuMsgErrPacket("Server not found: $msid", cid)

        val target = callback.value!!
        if (target.mss != ServerStatus.RUNNING && target.mss != ServerStatus.STOPPING) {
            return MuMsgWarnPacket("Start the server before sending commands", cid)
        }

        target.sendCommand(cmd.trim())
        return MuMsgOKPacket("Command Sent", cid)
    }

    // TODO: Unstable in ServerPool & MCJEServer
    suspend fun startMuServer(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.getMuServer(msid)
        return if(callback.isOk){
            callback.value!!.startMuServer()
            MuMsgOKPacket("MuServer Start Requested", cid)
        }else{
            MuMsgErrPacket("MuServer Start Failed: ${callback.msg}", cid)
        }
    }

    /**
     * 重启：转给 [MCJEServer.restartMuServer]，由它先把旧进程真停掉再起新的。
     *
     * @author Mu_Mu
     */
    fun restartMuServer(msid: String, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.getMuServer(msid)
        return if(callback.isOk){
            callback.value!!.restartMuServer()
            MuMsgOKPacket("MuServer Restarting", cid)
        }else{
            MuMsgErrPacket("MuServer Restart Failed: ${callback.msg}", cid)
        }
    }

    /**
     * 停止 / 强制停止：按 [MCJEServer.stopMuServer] 的真实执行结果回包。
     *
     * 以前不管成没成功一律回 OK，前端看不到失败、强停按钮也一直亮着像没反应。
     *
     * @author Mu_Mu
     */
    fun stopMuServer(msid: String, enforce: Boolean, cid: Long = Random.nextCallId()): MuPacket{
        val callback = ServerPool.getMuServer(msid)
        return if(callback.isOk){
            val server = callback.value!!
            val done = server.stopMuServer(enforce)
            if (done) {
                MuMsgOKPacket(if (enforce) "MuServer Force Stopped" else "MuServer Stopped", cid)
            } else {
                MuMsgErrPacket(
                    "MuServer ${if (enforce) "Force Stop" else "Stop"} Failed: not stopped (status=${server.mss.name})",
                    cid
                )
            }
        }else{
            MuMsgErrPacket("MuServer Stop Failed: ${callback.msg}", cid)
        }
    }
}