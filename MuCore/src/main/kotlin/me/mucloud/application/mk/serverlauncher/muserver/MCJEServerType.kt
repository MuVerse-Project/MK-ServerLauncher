package me.mucloud.application.mk.serverlauncher.muserver

import java.io.File

/**
 *  MuAPI | MCJEServer Type
 *
 *  - The Minecraft Server Type Marker, used to create, download and marked Minecraft Server in MuView.
 *  - Server Information Provider, including Download API, Available Version List API and Setting Files Structure.
 *
 * @since VoidLand V0 | DEV.1
 * @author Mu_Cloud
 */
abstract class MCJEServerType(
    val id: String,
    val isModded: Boolean,
    val name: String,
    val desc: String,
) {
    abstract fun getAvailableVersions(): List<String>

    /**
     * 取核心文件。
     *
     * `onProgress(已下载字节, 总字节)` 用来给前端报下载进度；不关心的地方可以不传。
     *
     * @since VoidLand V0 | DEV.2
     */
    abstract fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit = { _, _ -> }): File
    abstract fun getSettingFiles(): List<String>

    /**
     * 下载产物到「可直接启动的核心」之间的安装步骤。
     *
     * 原版系（Vanilla/Paper/Folia/Leaves）拿到 jar 就是核心，返回空列表；
     * Spigot 在这里声明跑 BuildTools，Forge/NeoForge 声明跑 installer。
     * 步骤由创建流程在「写入 core.jar 之前」按序执行，日志逐行推给前端。
     *
     * 返回的非空列表同时意味着本类型创建较慢，前端可以按需提示。
     *
     * @param serverDir 服务器目录（产物应该落到这里）
     * @param coreFile getCoreFile 的下载产物（可能是 BuildTools.jar / installer.jar）
     * @param vercode 请求的版本号
     * @param javaExec 该服务器绑定的 Java 环境可执行文件绝对路径
     * @since VoidLand V0 | DEV.3
     */
    open fun getInstallSteps(
        serverDir: File,
        coreFile: File,
        vercode: String,
        javaExec: String,
    ): List<InstallStep> = emptyList()

    /**
     * 安装步骤跑完后，从产物里定位真正的核心 jar。
     *
     * 默认行为：直接返回下载产物（原版系够用）。
     * Spigot 这类要编译的类型覆写它，在 serverDir 里 glob 出 spigot-<ver>.jar。
     *
     * @since VoidLand V0 | DEV.3
     */
    open fun locateCoreArtifact(serverDir: File, coreFile: File, vercode: String): File = coreFile

    /**
     * 模组端放 mod 的目录约定（如 "mods"）；非模组端为 null。
     *
     * 给 mkpack 的「加 mod 检查前置」和导入功能用。
     *
     * @since VoidLand V0 | DEV.3
     */
    open fun getModDirectory(): String? = null

    /**
     * 创建是否需要本地编译（如 Spigot 走 BuildTools）。
     *
     * 前端据此提示「首次创建需编译，约需几分钟」，并允许在创建表单上单独说明。
     *
     * @since VoidLand V0 | DEV.3
     */
    open fun requiresLocalBuild(): Boolean = false
}