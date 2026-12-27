package me.mucloud.application.mk.serverlauncher.muserver

import com.electronwill.nightconfig.core.file.FileConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.mucloud.application.mk.serverlauncher.MuCoreMini
import me.mucloud.application.mk.serverlauncher.mucore.MuStateResult
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.info
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.warn
import me.mucloud.application.mk.serverlauncher.muenv.JavaEnvironment
import me.mucloud.application.mk.serverlauncher.mupacket.api.MuPacket2View
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.MuServerLogPacket
import me.mucloud.application.mk.serverlauncher.mupacket.mucore.muserver.MuServerStatusPacket
import me.mucloud.application.mk.serverlauncher.muserver.ServerPool.randomMSID
import java.io.File
import java.io.PrintWriter
import java.time.LocalDateTime
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.properties.Delegates

private const val LOG_PREFIX: String = "MuServer"

/** 自动重开前的等待，留一点时间让端口和世界锁释放 */
private const val AUTO_RESTART_DELAY_MS: Long = 5000

/** 强制停止后等进程退出的上限；超时再兜底强杀一次并判失败 */
private const val FORCE_STOP_TIMEOUT_MS: Long = 8000

/**
 * 启动完成信号：`Done (3.214s)! For help, type "help"`
 *
 * 这是 MC 服务端在 stdout 上给出的**唯一确定判据**，收到它才认为真的起来了。
 */
private val STARTED_RE = Regex("""Done \(\d+(?:\.\d+)?s\)!""")

/**
 * 启动即失败的关键字：看到就直接进 ERROR，不用等进程退出。
 */
private val FAIL_RE = Regex(
    """(You need to agree to the EULA|Failed to start the minecraft server|Address already in use)"""
)

/** MuServer 事件流的缓冲深度；没有订阅者时按 DROP_OLDEST 丢弃，不阻塞发送方。 */
private const val EVENT_BUFFER: Int = 256

/** 留给新连接补发的日志行数；前端离开详情页时没人订阅 msec，日志会丢，靠这份补回去。 */
private const val LOG_BACKLOG_LIMIT: Int = 500

/** 收流用的调度器：都是阻塞 IO，单独开池，不占 Dispatchers.IO 的共享配额。 */
private object Dispat {
    val IO = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "MuServer-IO").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

/**
 * # | MuExtension - MCJEServer
 * ## MC Java Edition Server
 *
 * @since VoidLand V0 | DEV.1
 * @author Mu_Cloud
 */
class MCJEServer(
    // MuServer Basic Info
    val msi: Info,

    // MuServer Startup Config（可在 STOPPED 状态下被设置页替换）
    var mssc: StartupConfig,
){

    companion object {
        /** 服务器名长度上限。 */
        const val MAX_NAME_LENGTH: Int = 64

        /** 名字里一律不许出现的字符：路径分隔符、盘符冒号，以及 Windows 文件名禁用字符。 */
        private val ILLEGAL_NAME_CHARS: Set<Char> = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

        /**
         * 校验服务器名（**允许中文和普通空格**，别拿 `^[A-Za-z]` 之类把中文名挡掉）。
         *
         * 服务器名会被直接拼成 `servers/<name>` 目录，所以：
         * - 非 null、trim 后非空、长度不超过 [MAX_NAME_LENGTH]；
         * - 不含 `/`、`\`、`:`（路径分隔符与盘符冒号）、控制字符（`0x00..0x1F`）及 Windows 禁用字符；
         * - 不等于 `.` / `..`，不以 `.` 结尾（Windows 目录规范），不含连续的 `..`。
         *
         * 末尾空格的判断留在 trim 之后（trim 已去掉首尾空白），所以不会误放行 `"name "` 这种写法。
         *
         * @since VoidLand V0 | DEV.2
         * @author Mu_Mu
         */
        fun isValidServerName(raw: String?): Boolean {
            val name = raw?.trim() ?: return false
            if (name.isEmpty() || name.length > MAX_NAME_LENGTH) return false
            if (name == "." || name == "..") return false
            if (name.endsWith(".")) return false
            if (".." in name) return false
            if (name.any { it in ILLEGAL_NAME_CHARS || it.code < 0x20 || it.code == 0x7f }) return false
            return true
        }

        /**
         * 把服务器名解析成服务器目录，解析时上两道锁：
         * 1. 名字本身必须过 [isValidServerName]；
         * 2. 取 `canonicalFile` 之后再断言它落在服务器根目录之内（防 `..`、符号链接、盘符切换）。
         *
         * @throws IllegalArgumentException 名字非法，或解析出来的目录跑到服务器根目录外面
         * @since VoidLand V0 | DEV.2
         * @author Mu_Mu
         */
        fun resolveServerDir(name: String): File {
            require(isValidServerName(name)) { "Invalid server name: $name" }
            val base = MuCoreMini.getMuCoreConfig().getServerFolder().canonicalFile
            val dir = File(base, name.trim()).canonicalFile
            require(isInside(base, dir)) { "Server folder escapes server root: $name" }
            return dir
        }

        /** 这个目录是否在服务器根目录之内（删除等破坏性操作的兜底判断）。 */
        fun isInsideServerFolder(dir: File): Boolean {
            val base = runCatching { MuCoreMini.getMuCoreConfig().getServerFolder().canonicalFile }.getOrNull()
                ?: return false
            return runCatching { isInside(base, dir.canonicalFile) }.getOrDefault(false)
        }

        private fun isInside(base: File, target: File): Boolean =
            target.path.startsWith(base.path + File.separator)
    }

    // MuServer Core File
    private val instance: File = msi.msl.resolve("core.jar")

    // MuServer Status
    var mss: ServerStatus by Delegates.observable(ServerStatus.CREATING){ _, prev, current ->
        when(prev){
            ServerStatus.CREATING -> info(LOG_PREFIX, "Deploy ${msi.msid} Server Successfully.")
            ServerStatus.ERROR -> info(LOG_PREFIX, "${msi.msid} has been unlock and change to STOPPED Status. Please check the errors when running MuServer.")
            ServerStatus.RESTARTING -> info(LOG_PREFIX, "${msi.msid} has been restarted.")
            else -> info(LOG_PREFIX, "${msi.msid} Status changed from ${prev.name}(${prev.code}) to ${current.name}(${current.code})")
        }
        CoroutineScope(Dispatchers.IO).launch { sendToView(MuServerStatusPacket(this@MCJEServer, current)) }
    }; private set

    // MuServer Process Lock
    var mspl: MuServerProcessLck? = null
        private set

    // MuTasks
    val muTaskPool: MutableList<String> = mutableListOf()

    /** 连续自动重开的次数；成功进 RUNNING 就清零 */
    private val restartAttempts = AtomicInteger(0)

    // MuServer Event Channel
    // 带缓冲：没有订阅者时 tryEmit 直接丢弃最旧的，不会像无缓冲时那样把 emit 挂住
    val msec: MutableSharedFlow<MuPacket2View> = MutableSharedFlow(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * 最近的日志行。
     *
     * [msec] 的 `replay = 0`：前端离开详情页、连接一断，这期间 emit 的日志没有任何订阅者，
     * 按 DROP_OLDEST 直接丢掉；回来时面板就只剩「空白」，得等下一次输出才有东西。
     * 这里单独留一份滚动副本，新连接进来时先补发一遍。
     */
    private val logBacklog: ArrayDeque<MuServerLogPacket> = ArrayDeque()
    private val logBacklogLock = Any()

    /**
     * 收流与状态转移都在这个作用域里跑。
     * SupervisorJob：一条流崩了不影响另一条；terminate 时整体 cancel。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispat.IO)

    /**
     *  start() 递增。回调里拿到的 gen 与它不符就说明是旧进程的迟到事件，直接丢弃。
     */
    @Volatile
    private var generation: AtomicInteger = AtomicInteger(0)

    /**
     * 常驻的 stdin 写入端。只在进程退出或 terminate 时关闭，
     * 避免旧实现里每条命令都 new 一个 PrintWriter + use{} 把 stdin 关掉。
     */
    @Volatile
    private var stdinWriter: PrintWriter? = null

    // Server Process
    private lateinit var msp: Process

    // Server Configuration
    val msc: Configuration = Configuration()

    /**
     * 部署：铺 core.jar、同意 EULA、载入配置。
     *
     * 原实现在这里 `startMuServer(); stopMuServer(enforce = true)` —— 靠「起一次再杀掉」来生成
     * EULA 与 server.properties，但会一直卡在启动流程里（runProcess 阻塞），而且把状态搅乱。
     * 现在改成**只铺文件，不启动**；EULA 直接写死，配置由 [Configuration.tryLoad] 兜底生成。
     *
     * @param onProgress 细粒度进度：`(percent, stage)`，下载时会高频回调
     * @param onStep 里程碑步骤：`(percent, stage, message)`，只在跨阶段时回调一次，用来记流水
     * @param isCancelled 每段检查一次；返回 true 就抛 [ServerPool.MuCreateCancelled] 中断部署
     * @since VoidLand V0 | DEV.1
     */
    fun buildPlan(): List<ServerPool.MuCreatePlanStep> {
        // Stepper 的骨架。固定那几步 + 按类型决定要不要 installing——
        // 但此处不调用 getInstallSteps()：它要等下载完拿到 rawCore 才能问（按核心文件算），
        // 现在问会拿到假答案。取舍：installing 节点只按 requiresLocalBuild() 预判，
        // 具体子步骤的 label 不在这里拼；stepsPlan 保持「开跑前就定好、之后不变」的形态，序列化安全。
        val plan = mutableListOf(
            ServerPool.MuCreatePlanStep("preparing", "准备服务器目录"),
            ServerPool.MuCreatePlanStep("resolving", "解析下载地址"),
            ServerPool.MuCreatePlanStep("downloading", "下载核心"),
        )
        // 需要本地编译/安装的类型（Spigot / Forge / NeoForge）先把节点摆上，免得最慢的那类在 Stepper 上少一截。
        if (msi.type.requiresLocalBuild()) {
            plan += ServerPool.MuCreatePlanStep("installing", "编译安装核心")
        }
        plan += listOf(
            ServerPool.MuCreatePlanStep("verifying", "校验"),
            ServerPool.MuCreatePlanStep("writing", "写入 core.jar"),
            ServerPool.MuCreatePlanStep("eula", "写入 EULA"),
            ServerPool.MuCreatePlanStep("config", "载入配置"),
        )
        return plan
    }

    fun deploy(
        onProgress: (Int, String) -> Unit = { _, _ -> },
        onStep: (Int, String, String) -> Unit = { _, _, _ -> },
        isCancelled: () -> Boolean = { false },
    ) {
        info(LOG_PREFIX, "MuServer ${msi.msid} start deploying...")

        if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
        onStep(5, "preparing", "准备服务器目录：${msi.msl.name}")

        // 目录要先建出来：core.jar 与 eula.txt 都落在这里
        msi.msl.mkdirs()
        onProgress(8, "preparing")

        if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
        onStep(12, "resolving", "解析 ${msi.type.name} ${msi.version} 的核心下载地址")
        onProgress(15, "resolving")

        // 这一步是真正的大头：从上游下载核心（几十兆）。
        // percent 由字节进度算出，message 交给前端自己拼；这里只保证阶段切换时记一条流水。
        onStep(18, "downloading", "开始下载核心（${msi.type.name} ${msi.version}）")
        var lastLogged = -1
        var lastTick = 0L
        val rawCore = msi.type.getCoreFile(msi.version) { downloaded, total ->
            // 下载是唯一可能跑很久的一段，每块数据都查一次取消
            if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)

            // 下载占 18 - 68 这 50 个点；总字节拿不到时进度停在起点，别乱跳
            if (total > 0) {
                val ratio = (downloaded.toDouble() / total).coerceIn(0.0, 1.0)
                onProgress((18 + ratio * 50).toInt(), "downloading")
            }

            // 流水每 5% 记一条：比 10% 细，又不至于几十上百条把列表刷满
            if (total > 0) {
                val pct = ((downloaded * 100) / total).toInt() / 5 * 5
                if (pct > lastLogged) {
                    lastLogged = pct
                    onStep(
                        18 + (pct * 50 / 100),
                        "downloading",
                        "已下载 $pct%（${downloaded / 1048576} / ${total / 1048576} MB）",
                    )
                }
            } else {
                // 总字节未知（chunked）：退化成按已下载量报，10 秒一条，别刷屏
                val now = System.currentTimeMillis()
                if (now - lastTick >= 10_000) {
                    lastTick = now
                    onStep(18, "downloading", "已下载 ${downloaded / 1048576} MB")
                }
            }
        }

        if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
        onStep(70, "verifying", "校验下载结果：${rawCore.name}（${rawCore.length() / 1048576} MB）")
        onProgress(72, "verifying")

        // 有安装步骤的类型（Spigot 编译 / Forge installer）：在写入 core.jar 之前按序执行。
        // 日志逐行推给前端（走 onStep 流水 + INFO 级），取消与失败都在这里中断。
        val installSteps = msi.type.getInstallSteps(
            serverDir = msi.msl,
            coreFile = rawCore,
            vercode = msi.version,
            javaExec = msi.env.getAbsoluteExecPath(),
        )
        installSteps.forEachIndexed { idx, step ->
            if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
            val basePct = 72 + (idx * 12 / installSteps.size.coerceAtLeast(1))
            onStep(basePct, "installing", "(${idx + 1}/${installSteps.size}) ${step.label}")
            val code = step.execute(
                workDir = msi.msl,
                onLog = { line ->
                    sendToView(MuServerLogPacket(this, MuServerLogPacket.LogLevel.INFO, "[install] $line"))
                },
                isCancelled = isCancelled,
            )
            if (code !in step.successfulExitCodes) {
                throw IllegalStateException("${step.label} 失败（exit=$code），详见安装日志")
            }
        }

        // 编译/installer 类型的产物不是下载文件本身，交给类型自己定位
        val coreArtifact = if (installSteps.isEmpty()) rawCore
            else msi.type.locateCoreArtifact(msi.msl, rawCore, msi.version)

        if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
        onStep(86, "writing", "写入 core.jar")
        coreArtifact.copyTo(instance, overwrite = true)
        onProgress(82, "writing")

        if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
        onStep(86, "eula", "写入 eula.txt（已同意 Minecraft EULA）")
        msi.msl.resolve("eula.txt").writeText(
            """
            #By changing the setting below to TRUE you are indicating your agreement to our EULA.
            eula=true
            """.trimIndent() + System.lineSeparator()
        )
        onProgress(88, "eula")

        if (isCancelled()) throw ServerPool.MuCreateCancelled(msi.msid)
        onStep(92, "config", "载入服务器配置（缺失的项生成默认值）")
        msc.tryLoad()
        onProgress(94, "config")
    }

    /**
     * 部署完成：把状态从 [ServerStatus.CREATING] 推到 [ServerStatus.STOPPED]。
     *
     * 少了这一步，新建的服务器会一直显示「创建中」，而前端的启动 / 删除都要求 stopped，
     * 等于创建完就卡在那儿动不了。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun markDeployed() {
        if (mss == ServerStatus.CREATING) mss = ServerStatus.STOPPED
    }

    /**
     * 应用服务器设置（端口、内存、JVM 参数、GUI、Java 环境）。
     *
     * 只在 [ServerStatus.STOPPED] 时允许：运行中换环境或改端口，进程还挂在旧配置上，改了也没意义。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun applySettings(next: StartupConfig, nextEnv: JavaEnvironment): MuStateResult {
        if (mss != ServerStatus.STOPPED) {
            return MuStateResult(false, "Server must be stopped before changing settings")
        }
        mssc = next
        msi.env = nextEnv
        save()
        return MuStateResult.OK
    }

    /** 部署失败：直接落到 ERROR，别让它挂在创建中。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun markDeployFailed() {
        if (mss == ServerStatus.CREATING) mss = ServerStatus.ERROR
    }

    /**
     * 从磁盘读回来的服务器：进程肯定没在跑，状态一律从 [ServerStatus.STOPPED] 起步。
     *
     * 状态是运行期的东西，不该跟着文件走——以前连 `CREATING` 也被写进文件、又被带回来，
     * 结果重启一次，之前创建好的服务器全卡在「创建中」。
     *
     * @since VoidLand V0 | DEV.2
     */
    fun resetToStopped() {
        mss = ServerStatus.STOPPED
    }

    fun runMuTasks(): CompletableFuture<Void> {
        return CompletableFuture.runAsync {
            muTaskPool.forEach { tsk ->
                // stderr 合进 stdout：只读一路，就不会因为另一路缓冲区写满而互相等；
                // 再逐行读、逐行推给前端——readText() 要等进程退出才返回，任务日志会卡到最后一刻才出来。
                val proc = ProcessBuilder(tsk).redirectErrorStream(true).start()
                info("MuServer-${msi.msid}-MuTask", "Running MuTask.")
                proc.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        sendToView(
                            MuServerLogPacket(this@MCJEServer, MuServerLogPacket.LogLevel.INFO, line)
                        )
                    }
                }
                if (proc.waitFor() == 0) {
                    sendToView(
                        MuServerLogPacket(
                            this@MCJEServer,
                            MuServerLogPacket.LogLevel.INFO,
                            "MuServer-${msi.msid}-MuTask finished"
                        )
                    )
                } else {
                    sendToView(
                        MuServerLogPacket(
                            this@MCJEServer,
                            MuServerLogPacket.LogLevel.ERROR,
                            "MuServer-${msi.msid}-MuTask encountered an unexpected error!"
                        )
                    )
                }
            }
        }
    }

    /**
     * 启动服务器。
     *
     * 状态流：STOPPED → PREPARING（跑 MuTasks）→ STARTING（进程已起、等 Done）→ RUNNING。
     * RUNNING 只由 stdout 收到 `Done (x.xs)!` 时置位，不在本方法里猜。
     *
     * @since VoidLand V0 | DEV.1
     */
    fun startMuServer() {
        if (mss == ServerStatus.ERROR) {
            transition(ServerStatus.STOPPED, generation.get())
        }
        if (mss != ServerStatus.STOPPED) return

        // 应用重启后内存里的状态会丢，上一次拉起的进程却可能还活着（孤儿进程）。
        // 不清掉它，新进程会在世界目录的 session.lock 上撞车，直接报 Failed to start。
        clearStaleProcessLock()

        val gen = generation.incrementAndGet()
        transition(ServerStatus.PREPARING, gen)
        runMuTasks().get()
        if (gen != generation.get()) return

        transition(ServerStatus.STARTING, gen)
        runProcess(gen)
    }

    /**
     * 停止服务器。
     *
     * 普通停止只负责把状态推到 STOPPING 并发出 stop；最终 STOPPED 由 onProcessExit 收尾。
     * 强制停止 [enforce] 或 STARTING 阶段则直接杀进程树，**同步等到进程真的退出**再复位状态，
     * 按真实结果返回 —— 前端据此提示成功/失败，不再无脑显示 OK。
     *
     * ## 为什么允许在 STOPPING 状态下重发
     *
     * 服务端刚 `Done` 的那一瞬间控制台还不稳，`stop` 可能被拒（实测 Paper 26.3 会抛
     * `Command exception: /stop`）。以前一进 STOPPING 再点就直接 return，状态就永远卡在
     * 「停止中」，只能等进程自己退。现在 STOPPING 下再点会重发一次，给用户一条退路。
     *
     * ## 强制停止的适用状态
     *
     * STARTING / RUNNING / STOPPING / RESTARTING / IN_ERROR / ERROR 都可能有进程还在（卡死 /
     * 自动重启间隔里 / 状态错乱），一律允许强停：先按 pid 识别是不是这台的 core.jar 进程，
     * 再杀进程树并等它退。明确 STOPPED 的直接返回 false，不去碰可能被复用的 pid；
     * PREPARING（只是跑 MuTasks，服务端进程还没起）与 CREATING 也只回 false。
     *
     * @param enforce 强杀进程树并等待退出，对应 /api/v1/server/forcestop/{msid}
     * @return 是否真的停下来了（STOPPED 且进程已不在）
     * @since VoidLand V0 DEV.1
     */
    fun stopMuServer(enforce: Boolean = false): Boolean {
        val gen = generation.get()
        return when (mss) {
            // 进程还没加载完（STARTING），控制台指令大概率不认：普通停止也直接硬关（沿用原行为）
            ServerStatus.STARTING -> {
                info(LOG_PREFIX, "${msi.msid} stop requested while STARTING, force killing.")
                forceStopProcess(gen)
            }

            // 这几个状态下是否还有进程说不准（自动重启间隔 / 状态错乱），只接受强制停止
            ServerStatus.RESTARTING, ServerStatus.IN_ERROR, ServerStatus.ERROR -> {
                if (enforce) {
                    info(LOG_PREFIX, "${msi.msid} force stopping while ${mss.name}.")
                    forceStopProcess(gen)
                } else {
                    warn(LOG_PREFIX, "${msi.msid} stop requested while ${mss.name}，忽略（请用强制停止）")
                    false
                }
            }

            ServerStatus.RUNNING -> {
                if (enforce) {
                    info(LOG_PREFIX, "${msi.msid} force stopping.")
                    forceStopProcess(gen)
                } else {
                    transition(ServerStatus.STOPPING, gen)
                    requestStop(gen)
                    true
                }
            }

            // 已经发过 stop 但进程没退：普通停止重发一次，强制停止直接杀
            ServerStatus.STOPPING -> {
                if (enforce) {
                    info(LOG_PREFIX, "${msi.msid} force stopping while STOPPING.")
                    forceStopProcess(gen)
                } else {
                    requestStop(gen)
                    true
                }
            }

            // 明确 STOPPED / 还没起进程：没有可停的目标，也别碰可能被复用的 pid
            ServerStatus.STOPPED -> {
                if (enforce) warn(LOG_PREFIX, "${msi.msid} 已是 STOPPED，无需强制停止")
                false
            }

            else -> {
                if (enforce) warn(LOG_PREFIX, "${msi.msid} 当前 ${mss.name}，没有可强停的进程")
                false
            }
        }
    }

    /**
     * 强制停止：找到这台服务器的服务端进程（本进程句柄 [msp] 或 `mksl.lck` 里的 pid），
     * 杀整个进程树并等它真的退出，确认 `!isAlive` 后才清锁、复位到 STOPPED。
     *
     * 不依赖 `msp` 是否初始化 —— 接管来的进程（[adoptRunningProcess]）没有 [msp]，
     * 以前这里直接 `msp.destroyForcibly()` 抛 UninitializedPropertyAccessException 被吞掉了。
     *
     * @return 进程已退出（或本来就不在了）返回 true；进程仍活着返回 false
     */
    private fun forceStopProcess(gen: Int): Boolean {
        val lockFile = msi.msl.resolve("mksl.lck")
        val target = when (val lookup = resolveServerProcess()) {
            is ProcessLookup.Found -> lookup.target
            is ProcessLookup.Unverified -> {
                // pid 还在但不是（或无法确认是）这台的进程：拒绝误杀，如实报失败
                warn(LOG_PREFIX, "${msi.msid} 强制停止失败：pid=${lookup.pid} 归属无法确认，拒绝强杀")
                transition(ServerStatus.ERROR, gen)
                return false
            }
            ProcessLookup.Absent -> {
                // 进程本来就已经不在了：清掉残留锁并复位，不算失败
                info(LOG_PREFIX, "${msi.msid} 强制停止：进程已不在，清理残留锁并复位")
                clearProcessArtifacts(lockFile)
                finishStopped(gen)
                return true
            }
        }
        val handle = target.handle
        if (!handle.isAlive()) {
            clearProcessArtifacts(target.lockFile)
            finishStopped(gen)
            return true
        }

        info(LOG_PREFIX, "${msi.msid} force stopping pid=${handle.pid()} (${target.source})")
        killProcessTree(handle)

        // 等进程真正退出（Windows 上 taskkill 返回后通常已经退了）
        val exited = runCatching { handle.onExit().get(FORCE_STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.isSuccess
        if (!exited) {
            // 超时兜底：直接强杀一次，再等一小段
            warn(LOG_PREFIX, "${msi.msid} pid=${handle.pid()} 在 ${FORCE_STOP_TIMEOUT_MS}ms 内未退出，兜底强杀")
            runCatching { handle.destroyForcibly() }
            runCatching { handle.onExit().get(2_000, TimeUnit.MILLISECONDS) }
        }

        val stillAlive = runCatching { handle.isAlive }.getOrDefault(false)
        if (stillAlive) {
            warn(LOG_PREFIX, "${msi.msid} 强制停止失败：pid=${handle.pid()} 仍然存活")
            // 不静默卡在 STOPPING：如实标成 ERROR，前端能看到真实状态
            transition(ServerStatus.ERROR, gen)
            return false
        }

        // 确认进程已不在，再清锁文件、复位
        clearProcessArtifacts(target.lockFile)
        finishStopped(gen)
        info(LOG_PREFIX, "${msi.msid} force stopped pid=${handle.pid()}")
        return true
    }

    /** 强停/收尾时清掉运行时产物：锁文件、stdin 写入端；不在这里碰状态。 */
    private fun clearProcessArtifacts(lockFile: File) {
        runCatching { lockFile.delete() }
        runCatching { stdinWriter?.close() }
        stdinWriter = null
    }

    /** 强停确认进程已退出后把状态复位到 STOPPED（工作协程也在用 generation 丢弃旧事件）。 */
    private fun finishStopped(gen: Int) {
        if (gen != generation.get()) return
        if (mss != ServerStatus.STOPPED) mss = ServerStatus.STOPPED
    }

    /**
     * 找到这台服务器的服务端进程。
     *
     * 顺序：1) 自己拉起的 [msp]（有 Process 对象，最准，不走命令行核对）；
     * 2) `mksl.lck` 里的 pid —— 必须用 [isOwnedServerProcess] 核对命令行确实是这台的 core.jar，
     * 防止 pid 被系统复用后杀了无关进程。
     *
     * @return [ProcessLookup.Found] 找到并确认；[ProcessLookup.Unverified] pid 还活着但归属无法确认；
     *         [ProcessLookup.Absent] 已经没有活着的目标进程
     */
    private fun resolveServerProcess(): ProcessLookup {
        val lockFile = msi.msl.resolve("mksl.lck")
        if (::msp.isInitialized) {
            val proc = msp
            if (proc.isAlive) {
                return ProcessLookup.Found(ServerProcessTarget(proc.toHandle(), "msp", lockFile))
            }
        }

        val pid = readLockPid(lockFile)
        if (pid != null && pid > 0L) {
            val handle = ProcessHandle.of(pid).orElse(null)
            if (handle != null && handle.isAlive) {
                return if (isOwnedServerProcess(handle, pid)) {
                    ProcessLookup.Found(ServerProcessTarget(handle, "mksl.lck", lockFile))
                } else {
                    ProcessLookup.Unverified(pid)
                }
            }
        }

        return ProcessLookup.Absent
    }

    /**
     * 判断 [handle] 是不是这台服务器的服务端进程（用于 `mksl.lck` 里的 pid，防 pid 复用）。
     *
     * 规则：命令行里包含这台的 core.jar 绝对路径，或同时包含 `core.jar` 与服务器目录名。
     * 拿不到命令行（`commandLine` 为空）时**判为不匹配**——宁可强停失败报错，也不误杀无关进程。
     */
    private fun isOwnedServerProcess(handle: ProcessHandle, pid: Long): Boolean {
        val cmd = runCatching { handle.info().commandLine().orElse("") }.getOrDefault("")
        if (cmd.isBlank()) {
            warn(LOG_PREFIX, "pid $pid 拿不到命令行，无法核对归属，拒绝按该 pid 强杀")
            return false
        }
        val selfJar = instance.absolutePath
        return cmd.contains(selfJar) || (cmd.contains("core.jar") && cmd.contains(msi.msl.name))
    }

    /** 读 `mksl.lck` 里的 pid；解析失败返回 null。 */
    private fun readLockPid(lockFile: File): Long? {
        if (!lockFile.exists()) return null
        return runCatching {
            Json.parseToJsonElement(lockFile.readText())
                .let { it as kotlinx.serialization.json.JsonObject }["pid"]
                ?.let { it as kotlinx.serialization.json.JsonPrimitive }
                ?.content?.toLongOrNull()
        }.getOrNull()
    }

    /**
     * 杀进程树。
     *
     * - Windows：`taskkill /F /T /PID <pid>` 杀整棵树（启动器 → 真正 java 服务端这类子进程）。
     * - 其他平台：杀整个进程组（进程若自己成组），再用 descendants + destroyForcibly 兜底。
     *
     * 兜底不管平台都跑一遍 `descendants()` 清理残留子进程，最后再 destroyForcibly 根进程。
     */
    private fun killProcessTree(handle: ProcessHandle) {
        val pid = handle.pid()
        val os = System.getProperty("os.name", "").lowercase()
        if (os.contains("win")) {
            runCatching {
                ProcessBuilder("taskkill", "/F", "/T", "/PID", pid.toString())
                    .redirectErrorStream(true)
                    .start()
                    .inputStream.bufferedReader().use { it.readText() }
            }.onFailure { warn(LOG_PREFIX, "taskkill pid=$pid 失败：${it.message}") }
        } else {
            // Unix：先杀进程组（kill -TERM -<pgid>），不行再逐个强杀
            runCatching {
                ProcessBuilder("kill", "-TERM", "-$pid").start().waitFor(2, TimeUnit.SECONDS)
            }
        }

        // 兜底：先清理所有后代（先礼后兵），再动根进程
        val descendants = runCatching { handle.descendants().toList() }.getOrDefault(emptyList())
        descendants.reversed().forEach { child ->
            if (child.isAlive) runCatching { child.destroy() }
        }
        runCatching { handle.destroy() }
        descendants.forEach { child ->
            if (child.isAlive) runCatching { child.destroyForcibly() }
        }
        if (handle.isAlive) runCatching { handle.destroyForcibly() }
    }

    private data class ServerProcessTarget(
        val handle: ProcessHandle,
        /** 来源：msp / mksl.lck，仅用于日志 */
        val source: String,
        val lockFile: File,
    )

    /** [resolveServerProcess] 的查找结果 */
    private sealed interface ProcessLookup {
        data class Found(val target: ServerProcessTarget) : ProcessLookup
        /** pid 还活着，但命令行不属于这台服务器或拿不到命令行 */
        data class Unverified(val pid: Long) : ProcessLookup
        /** 没有活着的目标进程 */
        object Absent : ProcessLookup
    }

    /**
     * 关闭程序时用：停下这台服务器，并**等它真的退出**。
     *
     * 和 [stopMuServer] 的区别是这里同步等：启动器关掉之后再留一堆孤儿 MC 进程没有意义，
     * 但直接 destroyForcibly 又可能撕坏正在写的存档。所以顺序是——
     *   1. 发 `stop` 让服务端自己保存并退出
     *   2. 等最多 [graceMs] 毫秒
     *   3. 还没退就强制干掉
     *
     * 拿不到进程句柄（比如这次启动是接管来的）就只动 pid，不碰别的。
     *
     * @param graceMs 给服务端自己收尾的时间
     * @return 最终是否已经不在运行
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun shutdownBlocking(graceMs: Long = 20_000): Boolean {
        if (mss == ServerStatus.STOPPED) return true

        val proc: Process? = if (::msp.isInitialized && msp.isAlive) msp else null

        // 接管来的服务器没有我们的 Process 对象，只能按 mksl.lck 的 pid 处理（同样要核对归属）
        if (proc == null) {
            val target = when (val lookup = resolveServerProcess()) {
                is ProcessLookup.Found -> lookup.target
                is ProcessLookup.Unverified -> {
                    // pid 可能是被复用的无关进程：不碰它，也不清锁（留给下次启动再核对）
                    warn(LOG_PREFIX, "${msi.msid} 关闭时 pid=${lookup.pid} 归属无法确认，跳过停机")
                    return false
                }
                ProcessLookup.Absent -> {
                    runCatching { msi.msl.resolve("mksl.lck").delete() }
                    mss = ServerStatus.STOPPED
                    return true
                }
            }
            val handle = target.handle
            warn(LOG_PREFIX, "${msi.msid} 无法通过 stdin 停机（接管进程），结束进程树 pid=${handle.pid()}")
            killProcessTree(handle)
            val exited = runCatching { handle.onExit().get(5, TimeUnit.SECONDS) }.isSuccess
            if (!exited) runCatching { handle.destroyForcibly() }
            runCatching { msi.msl.resolve("mksl.lck").delete() }
            mss = ServerStatus.STOPPED
            return true
        }

        // 自己起的进程：先礼后兵
        val writer = stdinWriter
        if (writer != null && mss == ServerStatus.RUNNING) {
            runCatching {
                writer.println("stop")
                writer.flush()
            }.onFailure {
                warn(LOG_PREFIX, "${msi.msid} 关闭时发 stop 失败：${it.message}")
            }
        }

        val exited = runCatching { proc.onExit().get(graceMs, TimeUnit.MILLISECONDS) }.isSuccess
        if (!exited) {
            warn(LOG_PREFIX, "${msi.msid} 在 ${graceMs}ms 内没退出，强制结束")
            runCatching { proc.destroyForcibly() }
            runCatching { proc.onExit().get(10, TimeUnit.SECONDS) }
        }
        runCatching { msi.msl.resolve("mksl.lck").delete() }
        mss = ServerStatus.STOPPED
        return true
    }

    /**
     * 真正把 `stop` 送进 stdin。
     *
     * 不再先发一条装饰性的 `say`：那条在 Paper 26.3 上会 NPE（`getLevel()` 为空），
     * 顺带把紧随其后的 `stop` 一起带崩。写完只留一条 MuLogger 记录。
     *
     * @since VoidLand V0 | DEV.3
     */
    private fun requestStop(gen: Int) {
        if (gen != generation.get()) return

        val writer = stdinWriter
        if (writer == null) {
            // 接管来的进程没有 stdin：只能走统一的进程树强杀（不再直接碰可能未初始化的 msp）
            warn(LOG_PREFIX, "${msi.msid} stop requested but stdin is gone, killing process tree.")
            forceStopProcess(gen)
            return
        }

        runCatching {
            writer.println("stop")
            writer.flush()
        }.onSuccess {
            info(LOG_PREFIX, "${msi.msid} stop command sent. (gen=$gen)")
        }.onFailure { e ->
            warn(LOG_PREFIX, "${msi.msid} failed to send stop, killing process tree: ${e.message}")
            forceStopProcess(gen)
        }
    }

    /**
     * 重启：先真的把旧进程停掉，等它退出后再起新的。
     *
     * 以前的实现只发了一条 `say Server Restarting.`，根本没发 `stop`，
     * `msp.onExit().get()` 会永远等下去，状态就挂在 RESTARTING。
     *
     * @since VoidLand V0 | DEV.1
     */
    fun restartMuServer() {
        if (mss != ServerStatus.RUNNING) return

        val gen = generation.get()
        transition(ServerStatus.RESTARTING, gen)

        if (!::msp.isInitialized) {
            // 接管来的进程没有 Process 对象，等不了 onExit：强杀收尾后再起新的
            scope.launch {
                forceStopProcess(gen)
                if (gen != generation.get()) return@launch
                startMuServer()
            }
            return
        }

        requestStop(gen)

        scope.launch {
            runCatching { msp.onExit().get() }
            if (gen != generation.get()) return@launch
            transition(ServerStatus.STOPPED, gen)
            startMuServer()
        }
    }

    fun sendMessage(msg: String) {
        sendCommand("say [MKSL] $msg")
    }

    /**
     * 向服务端 stdin 发命令。
     *
     * 写入端是常驻的 [stdinWriter]，只在进程退出时关闭；
     * 旧实现每条命令都 `PrintWriter(...).use{}`，第一条之后 stdin 就废了。
     *
     * @since VoidLand V0 | DEV.1
     */
    fun sendCommand(cmd: String) {
        val writer = stdinWriter ?: return
        if (mss != ServerStatus.RUNNING && mss != ServerStatus.STOPPING) return
        runCatching {
            writer.println(cmd)
            writer.flush()
        }
    }

    fun sendToView(packet: MuPacket2View){
        if (packet is MuServerLogPacket) {
            synchronized(logBacklogLock) {
                logBacklog.addLast(packet)
                while (logBacklog.size > LOG_BACKLOG_LIMIT) logBacklog.removeFirst()
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            msec.emit(packet)
        }
    }

    /**
     * 最近日志的副本，给刚连上来的前端补发用。
     *
     * 先补发、再订阅 [msec]：中间那一瞬间新写的一两行会漏，但顺序不会乱；
     * 反过来的话旧日志会被排到新日志后面。
     */
    fun logBacklogSnapshot(): List<MuServerLogPacket> =
        synchronized(logBacklogLock) { logBacklog.toList() }

    /**
     * 起进程，并把 stdout / stderr 交给收流协程。
     *
     * 与原实现的区别：
     *  1. 不再 redirectOutput(file) —— stdout 也接回手上，才能匹配启动完成信号
     *  2. 不再 readText() 阻塞 —— 两个流各自在协程里逐行读
     *  3. stdinWriter 提成字段，整条生命周期只关闭一次
     *
     * @since VoidLand V0 | DEV.1
     */
    private fun runProcess(gen: Int) {
        val hJvmargs: List<String> = buildList {
            add("-Xms${mssc.minMemory}M")
            add("-Xmx${mssc.maxMemory}M")
            if (mssc.jvmFlag.isNotEmpty()) {
                mssc.jvmFlag.split(" ").filter { it.isNotEmpty() }.forEach { add(it) }
            }
        }

        // 命令顺序必须是 `java [JVM 参数] -jar <core.jar> [程序参数]`。
        // 以前写成 `java -jar -Xms.. -Xmx.. core.jar`：`-jar` 后面第一个非选项被当成 jar 路径，
        // JVM 直接报 `Unable to access jarfile -Xms1024M`。`--nogui` 是服务端自己的参数，得排在 jar 后面。
        val command: List<String> = buildList {
            add(msi.env.getAbsoluteExecPath())
            // 服务端默认按系统编码（中文 Windows 上是 GBK）输出，前端按 UTF-8 读就成了乱码。
            // 让服务端自己按 UTF-8 输出，两边的问号就没了（JDK 17 会忽略 stdout/stderr 两项，无副作用）。
            add("-Dfile.encoding=UTF-8")
            add("-Dstdout.encoding=UTF-8")
            add("-Dstderr.encoding=UTF-8")
            addAll(hJvmargs)
            add("-jar")
            add(instance.absolutePath)
            if (!mssc.hasGui) add("--nogui")
        }

        msp = ProcessBuilder(command)
            .directory(msi.msl)
            .redirectErrorStream(false)
            .start()

        mspl = MuServerProcessLck(msp.pid(), LocalDateTime.now().toString())
        generateMuServerLock()

        stdinWriter = PrintWriter(msp.outputStream, true)

        collectStream(msp.inputStream, gen)
        collectStream(msp.errorStream, gen)

        msp.onExit().thenAccept { p -> onProcessExit(p, gen) }
    }

    /**
     * 逐行收流：写日志文件 + 推给前端 + 判断状态。
     *
     * stdout 是启动完成信号（`Done (3.214s)!`）的来源；stderr 只做日志与失败兜底。
     *
     * @since VoidLand V0 | DEV.1
     */
    private fun collectStream(stream: java.io.InputStream, gen: Int) {
        scope.launch {
            val logFile = msi.msl.resolve("mksl-${msi.msid}.log")
            stream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (gen != generation.get()) return@useLines
                    runCatching { logFile.appendText(line + System.lineSeparator()) }
                    sendToView(
                        MuServerLogPacket(this@MCJEServer, MuServerLogPacket.LogLevel.INFO, line)
                    )
                    if (STARTED_RE.containsMatchIn(line)) {
                        restartAttempts.set(0)
                        transition(ServerStatus.RUNNING, gen)
                    } else if (FAIL_RE.containsMatchIn(line)) {
                        transition(ServerStatus.ERROR, gen)
                    }
                }
            }
        }
    }

    /**
     * 进程退出：唯一能把状态推到 STOPPED / ERROR 的地方。
     *
     * @since VoidLand V0 | DEV.1
     */
    private fun onProcessExit(p: Process, gen: Int) {
        runCatching { stdinWriter?.close() }
        stdinWriter = null
        if (gen != generation.get()) {
            return
        }
        val code = runCatching { p.exitValue() }.getOrDefault(-1)
        val current = mss

        // 自己 requesting stop / restart 引起的退出，不算异常，也不参与自动重开计数
        if (current == ServerStatus.STOPPING) {
            restartAttempts.set(0)
            transition(ServerStatus.STOPPED, gen)
            return
        }
        if (current == ServerStatus.RESTARTING) {
            transition(ServerStatus.STOPPED, gen)
            return
        }

        if (code == 0) {
            restartAttempts.set(0)
            transition(ServerStatus.STOPPED, gen)
            return
        }

        val attempt = restartAttempts.incrementAndGet()
        val limit = mssc.maxRestartAttempts.coerceAtLeast(0)
        if (mssc.autoRestart && attempt <= limit) {
            info(LOG_PREFIX, "${msi.msid} 异常退出（exit=$code），第 $attempt/$limit 次自动重开")
            transition(ServerStatus.IN_ERROR, gen)
            scope.launch {
                delay(AUTO_RESTART_DELAY_MS)
                if (gen != generation.get()) return@launch
                if (mss != ServerStatus.IN_ERROR) return@launch
                transition(ServerStatus.STOPPED, gen)
                startMuServer()
            }
            return
        }

        if (attempt > limit) {
            warn(LOG_PREFIX, "${msi.msid} 连续 $attempt 次异常退出，超过上限，停在 ERROR")
        }
        transition(ServerStatus.ERROR, gen)
    }

    /**
     * 状态转移的唯一入口。
     *
     * @param next 目标状态
     * @param gen  调用方认为的 generation；与当前不符则丢弃
     * @since VoidLand V0 | DEV.1
     */
    private fun transition(next: ServerStatus, gen: Int) {
        if (gen != generation.get()) return
        if (mss == next) return
        mss = next
    }

    /**
     * 清理上一次遗留的服务端进程。
     *
     * 只认 `mksl.lck` 里记着、且命令行里带 `core.jar` 的进程，别的 pid 一律不碰，
     * 免得 pid 被系统复用后误杀无关程序。
     *
     * @since VoidLand V0 | DEV.1
     * @author Mu_Mu
     */
    /**
     * 启动扫描：这台服务器上一次拉起的进程是不是还活着。
     *
     * 应用重启后内存状态丢了，但服务端进程可能还跑着。以前的做法是启动时直接杀掉，
     * 等于重启启动器就把所有服务器关了；现在改成先认出来、接管过来，状态标成 RUNNING。
     *
     * 判定很保守：`mksl.lck` 里的 pid 还活着，**并且**命令行里带这台服务器的 core.jar 路径，
     * 两个条件都满足才算同一个人，避免 pid 被系统复用后误认。
     *
     * 接管之后的限制：进程的 stdout 管道早就不在我们手里了，拿不到实时日志，
     * 所以只是「状态对了」，日志要靠 `mksl-<msid>.log` 里已经写下的那些。
     *
     * @return 接管成功返回 true
     * @since VoidLand V0 | DEV.2
     * @author Mu_Mu
     */
    fun adoptRunningProcess(): Boolean {
        val lck = msi.msl.resolve("mksl.lck")
        if (!lck.exists()) return false

        val pid = runCatching {
            Json.parseToJsonElement(lck.readText())
                .let { it as kotlinx.serialization.json.JsonObject }["pid"]
                ?.let { it as kotlinx.serialization.json.JsonPrimitive }
                ?.content?.toLongOrNull()
        }.getOrNull()
        if (pid == null || pid <= 0L) {
            runCatching { lck.delete() }
            return false
        }

        val handle = ProcessHandle.of(pid).orElse(null)
        if (handle == null || !handle.isAlive) {
            runCatching { lck.delete() }
            return false
        }

        // 命令里必须带这台服务器的 core.jar；只认 "core.jar" 认不出是哪台
        val selfJar = instance.absolutePath
        val cmd = runCatching { handle.info().commandLine().orElse("") }.getOrDefault("")
        val matches = cmd.contains(selfJar) ||
                (cmd.contains("core.jar") && cmd.contains(msi.msl.name.toString()))
        if (!matches) {
            warn(LOG_PREFIX, "残留 pid $pid 不属于 ${msi.msid}，跳过接管")
            return false
        }

        // 接管：标成 RUNNING，但不碰 stdin / stdout——那条管道随上一个进程一起没了
        generation.incrementAndGet()
        restartAttempts.set(0)
        mss = ServerStatus.RUNNING
        mspl = MuServerProcessLck(pid, runCatching {
            handle.info().startInstant().orElse(null)?.toString() ?: ""
        }.getOrDefault(""))
        info(LOG_PREFIX, "已接管正在运行的服务端进程 pid=$pid（${msi.msid}），日志从历史文件读取")
        sendToView(MuServerLogPacket(this, MuServerLogPacket.LogLevel.WARN,
            "[MuView] 检测到该服务端进程在本程序重启前就已运行，已接管状态；实时日志不可用，可查看历史日志文件。"))
        return true
    }

    private fun clearStaleProcessLock() {
        val lck = msi.msl.resolve("mksl.lck")
        if (!lck.exists()) return

        val pid = runCatching {
            Json.parseToJsonElement(lck.readText())
                .let { it as kotlinx.serialization.json.JsonObject }["pid"]
                ?.let { it as kotlinx.serialization.json.JsonPrimitive }
                ?.content?.toLongOrNull()
        }.getOrNull()
        if (pid == null || pid <= 0L) {
            runCatching { lck.delete() }
            return
        }

        val handle = ProcessHandle.of(pid).orElse(null)
        if (handle == null || !handle.isAlive) {
            runCatching { lck.delete() }
            return
        }

        val cmd = runCatching { handle.info().commandLine().orElse("") }.getOrDefault("")
        if (!cmd.contains("core.jar")) {
            warn(LOG_PREFIX, "残留 pid $pid 不像本服务器的进程，跳过清理")
            return
        }

        info(LOG_PREFIX, "发现上次遗留的服务端进程 $pid，先清理再启动")
        runCatching { handle.destroyForcibly() }
        runCatching { handle.onExit().get(10, TimeUnit.SECONDS) }
        runCatching { lck.delete() }
    }

    private fun generateMuServerLock(){
        val lckFile = msi.msl.resolve("mksl.lck")
        val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true        // 解析时忽略未知字段
            isLenient = true                // 宽松解析（如允许非引号字符串）
            encodeDefaults = true           // 编码默认值
            explicitNulls = false           // 不编码 null 值
        }
        if(!lckFile.exists()) lckFile.createNewFile()
        lckFile.writeText(json.encodeToString(mspl))
    }

    /**
     * # MuServer Saver
     *
     * Save the MuServer Info (not only [MCJEServer.Info]) and Status as File when called.
     */
    fun save(){
        msc.configFile.parentFile?.mkdirs()
        msc.configFile.writeText(MuCoreMini.gson.toJson(this), Charsets.UTF_8)
    }

    @Serializable
    data class Info(
        val msid: String = randomMSID(),
        var name: String,
        val version: String,
        @Contextual val type: MCJEServerType,
        var desc: String,
        @Contextual var env: JavaEnvironment,
        // 走统一的安全解析：名字非法 / 目录跑到 servers 外面会直接抛 IllegalArgumentException
        @Contextual val msl: File = resolveServerDir(name)
    )

    @Serializable
    data class MuServerProcessLck(
        val pid: Long,
        /** ISO 文本（`LocalDateTime.toString()`）；kotlinx 没有 LocalDateTime 的默认 serializer，字段改成 String 才落得下盘 */
        val startTime: String,
    )

    @Serializable
    data class StartupConfig(
        val minMemory: Int,
        val maxMemory: Int,
        val hasGui: Boolean = false,
        val jvmFlag: String = "",
        var port: Int,
        /** 异常退出后是否自动重开（Beta） */
        var autoRestart: Boolean = true,
        /** 自动重开的最长连续次数，到顶就停在 ERROR */
        var maxRestartAttempts: Int = 3,
    ){

        init {
            //HeZhijun Fix:后续可以添加试错或在前端解决，先抛异常
            check(port in 1..65535){"Port must be between 1 and 65535"}
        }

        override fun toString(): String = StringBuilder().apply {
            append(" -Xms${minMemory}M")
            append(" -Xmx${maxMemory}M")
            if(jvmFlag.isNotEmpty()) append(" $jvmFlag")
            if(!hasGui) append(" --nogui")
        }.toString()
    }

    inner class Configuration{
        private val serverProperties: Properties = Properties()
        private val instances: MutableList<FileConfig> = mutableListOf()

        /**
         * 服务器自身的描述文件，绝对路径。
         *
         * 以前这里是 `FileConfig.builder("MK-ServerLauncher.json")`：项目只引入了 `night-config:yaml`，
         * `.json` 后缀根本没有可用格式，构造时就抛 `No suitable format for MK-ServerLauncher.json`；
         * 而且用的是相对路径，会落到进程工作目录。现在由 [MCJEServer.save] 用 gson 直接写这个文件。
         */
        val configFile: File = msi.msl.resolve("MK-ServerLauncher.json")

        fun getAvailablePaths2File(): List<File>{
            val paths: MutableList<File> = mutableListOf()
            msi.type.getSettingFiles().forEach { p ->
                val rawPath = msi.msl.resolve(p)
                if(rawPath.isFile){
                    paths.add(rawPath)
                }else{
                    warn(LOG_PREFIX, "MuServer ${msi.msid} Type Error: Unknown config path $rawPath")
                }
            }
            return paths
        }

        fun tryLoad(){
            val propsFile = msi.msl.resolve("server.properties")
            if (propsFile.exists()) {
                serverProperties.load(propsFile.reader())
            } else {
                warn(LOG_PREFIX, "server.properties canot found in ${msi.msl} , sodefaults")
            }

            getAvailablePaths2File().forEach { p ->
                instances.add(FileConfig.of(p))
            }
        }
    }
}



