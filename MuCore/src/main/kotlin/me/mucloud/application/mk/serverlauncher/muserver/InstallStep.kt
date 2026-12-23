package me.mucloud.application.mk.serverlauncher.muserver

/**
 *  一条安装步骤。
 *
 *  某些服务器类型拿到「下载产物」后并不能直接当核心用（Spigot 要跑 BuildTools 编译、
 *  Forge/NeoForge 要跑 installer），这些后续动作声明在这里，由创建流程统一执行；
 *  stdout/stderr 逐行回调 [onLog]，前端实时可看。
 *
 * @param label 步骤名，给前端步骤条直接显示（「编译 Spigot 核心」）
 * @param command 完整命令行，含 java 可执行文件路径
 * @param successfulExitCodes 视为成功的退出码，默认 [0]
 * @since VoidLand V0 | DEV.3
 * @author Mu_Mu
 */
class InstallStep(
    val label: String,
    val command: List<String>,
    val successfulExitCodes: Set<Int> = setOf(0),
) {
    /**
     * 执行本步骤，逐行回调输出。
     *
     * @param workDir 工作目录（服务器目录）
     * @param onLog 每行输出回调；-install 阶段的取消也走这个回调里抛异常中断
     * @param isCancelled 取消检查，返回 true 抛 [ServerPool.MuCreateCancelled]
     * @return 进程退出码
     */
    fun execute(
        workDir: java.io.File,
        onLog: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): Int {
        val proc = ProcessBuilder(command)
            .directory(workDir)
            .redirectErrorStream(true)   // BuildTools/Maven 的输出大量走 stderr，合并成一路逐行读
            .start()

        // 单独线程收流：waitFor 与读流不能在同一线程里互相等
        val reader = Thread {
            proc.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (isCancelled()) {
                        proc.destroyForcibly()
                        throw ServerPool.MuCreateCancelled(workDir.name)
                    }
                    onLog(line)
                }
            }
        }.apply { isDaemon = true; start() }

        val code = proc.waitFor()
        reader.join(10_000)
        return code
    }
}
