package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.reflect.TypeToken
import me.mucloud.application.mk.serverlauncher.MuCoreMini
import me.mucloud.application.mk.serverlauncher.MuCoreMini.gson
import me.mucloud.application.mk.serverlauncher.mucore.MuResult
import me.mucloud.application.mk.serverlauncher.mucore.MuStateResult
import me.mucloud.application.mk.serverlauncher.mucore.MuUtils.any
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.info
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.warn
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.err
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.UNKNOWN
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.PAPER
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.LEAVES
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.FORGE
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.NEOFORGE
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.SPIGOT
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.FABRIC
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.ARCLIGHT
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.ARCLIGHT_FABRIC
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.FOLIA
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.CATSERVER
import me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.MOHIST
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
        regType(FORGE)
        regType(NEOFORGE)
        regType(SPIGOT)
        regType(FABRIC)
        regType(CATSERVER)
        regType(MOHIST)
        regType(ARCLIGHT)
        regType(ARCLIGHT_FABRIC)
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
     * 部署在后台线程里跑，前端拿 `msid` 轮询 `GET /api/v1/server/createProgress/{msid}`。
     *
     * 2026-12-08 细化：原来只有 `{percent, stage, error}` 三个字段，看不出卡在哪一步。
     * 现在多带三样东西——
     * - `message`：这一步正在做什么，给前端直接显示
     * - `bytesDownloaded` / `bytesTotal`：下载核心时的字节数，`total` 拿不到时为 -1
     * - `steps`：按时间追加的步骤流水，失败时能一眼看到停在哪一条
     *
     * 旧字段全部保留，前端不改也能照常用。
     *
     * @param percent 0 - 100
     * @param stage 阶段名（accepted / preparing / resolving / downloading / verifying /
     *              writing / eula / config / done / error）
     * @param error 失败原因，成功时为 null
     * @param message 当前步骤的人话描述
     * @param bytesDownloaded 已下载字节，非下载阶段为 0
     * @param bytesTotal 总字节，未知为 -1
     * @param steps 步骤流水
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    data class MuCreateProgress(
        val percent: Int,
        val stage: String,
        val error: String? = null,
        val message: String = "",
        val bytesDownloaded: Long = 0,
        val bytesTotal: Long = -1,
        /** 下载速度（字节/秒），最近两秒的滑动平均；非下载阶段为 0 */
        val speedBps: Long = 0,
        /** 预计剩余秒数，算不出来为 -1 */
        val etaSeconds: Int = -1,
        val steps: List<MuCreateStep> = emptyList(),
        /**
         * 本次创建的步骤计划（Stepper 用）。
         *
         * 和 [steps] 不一样：[steps] 是「已经发生过什么」的流水，这里是「一共要走哪几步」的模板，
         * 按固定顺序排好，前端据此画 Stepper 并把当前 [stage] 对到对应节点上。
         * 默认空列表——旧数据 / 还没开始部署时不会多出字段。
         */
        val stepsPlan: List<MuCreatePlanStep> = emptyList(),
    )

    /**
     * 步骤计划的一条：Stepper 上的一个节点。
     *
     * @param id 阶段名，与 [MuCreateProgress.stage] 对齐（preparing / resolving / downloading /
     *           installing / verifying / writing / eula / config）
     * @param label 给人看的名字
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    data class MuCreatePlanStep(
        val id: String,
        val label: String,
    )

    /** 步骤流水的一条：什么时候、哪一步、在做什么 */
    data class MuCreateStep(
        val at: Long,
        val stage: String,
        val message: String,
        val level: String = "INFO",
    )

    private val createProgress = java.util.concurrent.ConcurrentHashMap<String, MuCreateProgress>()

    /**
     * 正在部署的取消标记。
     *
     * 「取消创建」要能把跑到一半的部署停下来——不然下载还在继续，半截目录刚删完又被写回来。
     * 部署线程每一段都查一次这个标记（见 [isCreateCancelled]），查到就抛 [MuCreateCancelled]。
     */
    class MuCreateCancelled(msid: String) : RuntimeException("创建已取消：$msid")

    private val cancelledCreate = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** 部署过程自己查：这一步还该不该继续 */
    fun isCreateCancelled(msid: String): Boolean = msid in cancelledCreate

    fun getCreateProgress(msid: String): MuCreateProgress? = createProgress[msid]

    /**
     * 更新进度。
     *
     * 下载阶段每几十毫秒就会来一次，这一步**只覆盖 percent / 字节 / message，不追加步骤流水**，
     * 否则 steps 会被几百条同样的「正在下载」淹掉。要记流水用 [reportStep]。
     */
    /**
     * 写入本次创建的步骤计划（Stepper 模板）。
     *
     * 在部署开跑前调一次，之后 [reportProgress] / [reportStep] 都从 prev 透传 stepsPlan，
     * 不会把它冲掉。
     */
    private fun reportPlan(msid: String, plan: List<MuCreatePlanStep>) {
        val prev = createProgress[msid]
        createProgress[msid] = MuCreateProgress(
            percent = prev?.percent ?: 0,
            stage = prev?.stage ?: "accepted",
            error = prev?.error,
            message = prev?.message.orEmpty(),
            bytesDownloaded = prev?.bytesDownloaded ?: 0,
            bytesTotal = prev?.bytesTotal ?: -1,
            speedBps = prev?.speedBps ?: 0,
            etaSeconds = prev?.etaSeconds ?: -1,
            steps = prev?.steps.orEmpty(),
            stepsPlan = plan,
        )
    }

    private fun reportProgress(
        msid: String,
        percent: Int,
        stage: String,
        error: String? = null,
        message: String = "",
        downloaded: Long = 0,
        total: Long = -1,
    ) {
        val prev = createProgress[msid]
        // 速度只在下载阶段算；其余阶段清零，别让前端显示上一段残留的「4.2 MB/s」
        val speed = if (stage == "downloading") sampleSpeed(msid, downloaded) else 0L
        val eta = if (stage == "downloading" && speed > 0 && total > downloaded && total > 0) {
            ((total - downloaded) / speed).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } else -1
        createProgress[msid] = MuCreateProgress(
            percent = percent,
            stage = stage,
            error = error,
            message = message.ifBlank { prev?.message.orEmpty() },
            bytesDownloaded = downloaded,
            bytesTotal = total,
            speedBps = speed,
            etaSeconds = eta,
            steps = prev?.steps.orEmpty(),
            stepsPlan = prev?.stepsPlan.orEmpty(),
        )
        if (stage != "downloading") speedSamples.remove(msid)
    }

    /**
     * 下载速度采样。
     *
     * 只保留最近 2 秒的样本：窗口太短数字乱跳，太长又跟不上速度变化。
     * 首块数据（或断流后重连的首块）样本不足，直接给 0，前端显示「计算中」。
     */
    private val speedSamples = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Pair<Long, Long>>>()

    private fun sampleSpeed(msid: String, downloaded: Long): Long {
        val now = System.currentTimeMillis()
        val q = speedSamples.computeIfAbsent(msid) { ArrayDeque() }
        q.addLast(now to downloaded)
        // 丢掉窗口外的
        while (q.size > 2 && now - q.first().first > 2000) q.removeFirst()
        if (q.size < 2) return 0
        val (t0, b0) = q.first()
        val dt = now - t0
        if (dt <= 0) return 0
        return (((downloaded - b0) * 1000) / dt).coerceAtLeast(0)
    }

    /**
     * 记一条步骤流水，同时更新当前阶段。
     *
     * @param level INFO / WARN / ERROR，前端按它上色
     */
    private fun reportStep(
        msid: String,
        percent: Int,
        stage: String,
        message: String,
        level: String = "INFO",
        error: String? = null,
    ) {
        val prev = createProgress[msid]
        val step = MuCreateStep(System.currentTimeMillis(), stage, message, level)
        // 步骤流水封顶 100 条：创建流程撑死几十条，留余量也不至于无限涨
        val steps = (prev?.steps.orEmpty() + step).takeLast(100)
        createProgress[msid] = MuCreateProgress(
            percent = percent,
            stage = stage,
            error = error,
            message = message,
            bytesDownloaded = prev?.bytesDownloaded ?: 0,
            bytesTotal = prev?.bytesTotal ?: -1,
            steps = steps,
            stepsPlan = prev?.stepsPlan.orEmpty(),
        )
    }

    /**
     * 注册并部署。
     *
     * 部署要下载核心（几十兆），同步跑会把 HTTP 请求挂到超时、也把调用方锁住；
     * 改成后台执行，前端拿 msid 轮询 [getCreateProgress] 看阶段。
     *
     * 注意：**池子里有这条记录 ≠ 部署成功**。部署失败时这里会把记录摘掉、清掉半截目录，
     * 否则列表里会留一条永远 ERROR 的幽灵服务器（2026-12-08 踩过）。
     */
    fun regMuServer(ms: MCJEServer): MuStateResult{
        val callback = importMuServer(ms)
        // 以前这里失败也继续往下跑，最后还报成功；校验不过就该原样退回
        if(!callback.isOk) return callback

        val msid = ms.msi.msid
        cancelledCreate.remove(msid)
        reportStep(msid, 0, "accepted", "已受理，进入后台部署队列")
        // 步骤计划：开跑前先摆好 Stepper 骨架（不含 installing，见 MCJEServer.buildPlan 的注释）
        reportPlan(msid, ms.buildPlan())
        java.util.concurrent.CompletableFuture.runAsync {
            runCatching {
                ms.deploy(
                    onProgress = { percent, stage -> reportProgress(msid, percent, stage) },
                    onStep = { percent, stage, message -> reportStep(msid, percent, stage, message) },
                    isCancelled = { isCreateCancelled(msid) },
                )
                // 先落状态再写盘：反过来的话文件里存的还是 CREATING
                if (isCreateCancelled(msid)) throw MuCreateCancelled(msid)
                ms.markDeployed()
                reportStep(msid, 95, "saving", "写入服务器描述文件")
                ms.save()
                reportStep(msid, 100, "done", "创建完成，服务器已就绪")
            }.onFailure { e ->
                // 取消不是失败：目录与池子条目由取消的那一边负责收拾，这里只留个记录
                if (e is MuCreateCancelled) {
                    info(LOG_PREFIX, "Deploy $msid cancelled by user")
                    return@onFailure
                }
                warn(LOG_PREFIX, "Deploy $msid failed: ${e.message}")
                ms.markDeployFailed()
                reportStep(
                    msid, createProgress[msid]?.percent ?: 0, "error",
                    "创建失败：${e.message ?: e::class.java.simpleName}",
                    level = "ERROR",
                    error = e.message ?: e::class.java.simpleName,
                )
                // 半截目录（core.jar / eula.txt）留着没用，下次用同 msid 重建还会撞名字
                Pool.remove(ms)
                runCatching { ms.msi.msl.deleteRecursively() }
                    .onFailure { err(LOG_PREFIX, "Cleanup $msid failed: ${it.message}") }
            }
        }
        return MuStateResult.OK
    }

    fun validate(ms: MCJEServer): MuStateResult {
        val msi = ms.msi
        val port = ms.mssc.port

        // 名字先过一遍：它会被拼成 servers/<name> 目录，非法字符 / .. 一律不许落盘
        if (!MCJEServer.isValidServerName(msi.name)) {
            return MuStateResult(false, "Invalid server name: ${msi.name}")
        }
        // 目录必须落在服务器根目录里（纵深防御：即便 msl 是外部带进来的也不放过）
        if (!MCJEServer.isInsideServerFolder(msi.msl)) {
            return MuStateResult(false, "Server folder is outside the server root: ${msi.msl}")
        }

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

    /**
     * 「取消创建」：只对还在创建中的服务器有效。
     *
     * 做的事：打取消标记（让后台部署自己停下来）→ 摘掉池子条目 → 清进度 → 删掉半截目录。
     * 和 [delMuServer] 的区别就在这里——这个只用来收拾建到一半的东西，不检查运行状态，
     * 也不管有没有世界存档（创建中本来就没有）。
     *
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun cancelCreate(msid: String): MuStateResult{
        val callback = getMuServer(msid)
        if(!callback.isOk){
            return MuStateResult(false, "MCJEServer not found: $msid")
        }
        val target = callback.value!!
        if (target.mss != ServerStatus.CREATING) {
            return MuStateResult(false, "Only a server that is still being created can be cancelled: $msid (${target.mss.name})")
        }

        // 先打标记：部署线程看到就抛 MuCreateCancelled，不再往下写文件
        cancelledCreate.add(msid)
        Pool.remove(target)
        createProgress.remove(msid)
        if (MCJEServer.isInsideServerFolder(target.msi.msl)) {
            runCatching { target.msi.msl.deleteRecursively() }
                .onFailure { warn(LOG_PREFIX, "Cleanup cancelled $msid failed: ${it.message}") }
        } else {
            warn(LOG_PREFIX, "Refuse to clean up $msid: folder is outside the server root")
        }
        // 标记留一会儿：部署线程可能正卡在下载回调里，立刻清掉它就看不见了
        java.util.concurrent.CompletableFuture.runAsync {
            Thread.sleep(2000)
            cancelledCreate.remove(msid)
        }
        return MuStateResult.OK
    }

    /**
     * 「彻底删除」：连目录一起删掉，不可恢复。
     *
     * 必须已经停止——跑着的服务器删目录会把正在写的存档撕坏，所以这里挡一道。
     * 创建中的服务器也别走这条，用 [cancelCreate]。
     *
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun delMuServer(msid: String): MuStateResult{
        val callback = getMuServer(msid)
        if(!callback.isOk){
            return MuStateResult(false, "MCJEServer not found: $msid")
        }
        val target = callback.value!!
        if (target.mss != ServerStatus.STOPPED && target.mss != ServerStatus.ERROR) {
            return MuStateResult(false, "Stop the server before deleting it: $msid (${target.mss.name})")
        }
        // 删目录前再确认一次它确实在服务器根目录里，别被带歪的 msl 删到别处去
        if (!MCJEServer.isInsideServerFolder(target.msi.msl)) {
            return MuStateResult(false, "Refuse to delete a folder outside the server root: $msid")
        }
        runCatching { target.msi.msl.deleteRecursively() }
            .onFailure { return MuStateResult(false, "Delete $msid failed: ${it.message}") }
        Pool.remove(target)
        createProgress.remove(msid)
        return MuStateResult.OK
    }

    /**
     * 「移出列表」：只摘掉池子条目，**不删目录**。
     *
     * 服务器还被别的地方引用、或者只想让它暂时不在列表里的时候用这个，随时能再扫回来。
     */
    fun removeMuServer(msid: String): MuStateResult{
        val callback = getMuServer(msid)
        if(!callback.isOk){
            return MuStateResult(false, "MCJEServer not found: $msid")
        }
        val target = callback.value!!
        if (target.mss == ServerStatus.RUNNING || target.mss == ServerStatus.STARTING
            || target.mss == ServerStatus.STOPPING) {
            return MuStateResult(false, "Stop the server before removing it: $msid (${target.mss.name})")
        }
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
                    // 单条坏配置不能连累整轮扫描：名字非法（目录名带 .. / 越界）时解析会抛异常，跳过这一台就好
                    val ms = runCatching {
                        gson.fromJson(FileReader(target, StandardCharsets.UTF_8), object: TypeToken<MCJEServer>() {})
                    }.getOrNull()
                    if (ms == null) {
                        warn(LOG_PREFIX, "Skipped invalid server description in $f")
                        return@fl
                    }
                    if (!MCJEServer.isInsideServerFolder(ms.msi.msl)) {
                        warn(LOG_PREFIX, "Skipped ${ms.msi.msid}: server folder is outside the server root")
                        return@fl
                    }
                    // 扫完顺手看看这台是不是在上次退出时还在跑：是的话接管过来，别当成 STOPPED
                    runCatching { ms.adoptRunningProcess() }
                        .onFailure { warn(LOG_PREFIX, "Adopt ${ms.msi.msid} failed: ${it.message}") }
                    Pool.add(ms)
                }
            }
        }
    }

    /**
     * 关闭程序时把所有还在跑的服务器停掉。
     *
     * 并行停：一台一台等的话，五台服务器就要等两分钟，窗口卡在那儿不动。
     * 每台的等待都在各自线程里，最后合并成一个总超时。
     *
     * @param graceMs 每台给服务端自己收尾的时间
     * @return 停下来的台数
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun shutdownAll(graceMs: Long = 20_000): Int {
        val running = Pool.filter {
            it.mss == ServerStatus.RUNNING || it.mss == ServerStatus.STARTING ||
                    it.mss == ServerStatus.STOPPING || it.mss == ServerStatus.RESTARTING
        }
        if (running.isEmpty()) return 0

        info(LOG_PREFIX, "Shutting down ${running.size} running server(s) exit...")
        val futures = running.map { ms ->
            java.util.concurrent.CompletableFuture.supplyAsync {
                runCatching { ms.shutdownBlocking(graceMs) }
                    .onFailure { warn(LOG_PREFIX, "Shutdown ${ms.msi.msid} failed: ${it.message}") }
                    .getOrDefault(false)
            }
        }
        futures.forEach { f -> runCatching { f.get(graceMs + 15_000, java.util.concurrent.TimeUnit.MILLISECONDS) } }
        val done = futures.count { runCatching { it.getNow(false) }.getOrDefault(false) }
        info(LOG_PREFIX, "Shutdown finished: $done/${running.size}")
        return done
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


