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
}