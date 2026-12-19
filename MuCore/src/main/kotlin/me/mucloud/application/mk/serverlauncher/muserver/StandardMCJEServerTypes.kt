package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.JsonElement
import me.mucloud.application.mk.serverlauncher.mucore.MuAppDir
import me.mucloud.application.mk.serverlauncher.mucore.external.MuHTTPClient
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.err
import java.io.File
import java.net.URL

object StandardMCJEServerTypes {

    private const val MOJANG_VERSION_MANIFEST = "https://launchermeta.mojang.com/mc/game/version_manifest.json"
    private const val PAPER_API = "https://fill.papermc.io/v3/projects/paper"
    private const val FOLIA_API = "https://fill.papermc.io/v3/projects/folia"
    private const val LEAVES_API = "https://api.leavesmc.org/v2/projects/leaves"

    /**
     * 下载核心到缓存目录。
     *
     * `onProgress(已下载, 总字节)` 一路透传给 [MuHTTPClient.downloadFile]；
     * 缓存目录改走 `MuAppDir`（以前是 `File("cache")`，从哪儿启动就落在哪儿）；下载中途失败会把半截文件删掉。
     */
    private fun downloadToTemp(url: String, prefix: String, onProgress: (Long, Long) -> Unit): File {
        val dir = MuAppDir.root.resolve("cache").toFile()
        dir.mkdirs()
        val target = File(dir, "$prefix-core.jar")
        return try {
            MuHTTPClient.downloadFile(url, target, onProgress)
            target
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }

    val VANILLA = object : MCJEServerType("vanilla", false, "Vanilla", "Minecraft 原生服务器核心") {
        private var tmpMeta: Map<String, String> = emptyMap()

        override fun getAvailableVersions(): List<String>{
            val rawVersions = MuHTTPClient.getJsonArray(MOJANG_VERSION_MANIFEST, "versions")
            tmpMeta = rawVersions
                .filter {
                    it.asJsonObject.get("type").asString == "release"
                }.associate{
                    val l = it.asJsonObject
                    l["id"].asString to l["url"].asString
                }
            return tmpMeta.keys.toList()
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File {
            val metaURL: String? = tmpMeta[vercode]
            check(!metaURL.isNullOrBlank()) {
                err("StandardMCJEServerTypeURLFetcher", "Core file \"$vercode\" does not exist.")
            }
            // manifest 里那个 url 给的是**版本元数据**（arguments / libraries / downloads ...），不是 jar。
            // 以前直接把元数据当核心下载，落下来的是一段 JSON，启动时报 Invalid or corrupt jarfile（2026-12-08 踩过）。
            // 真正的服务端 jar 在元数据的 downloads.server.url。
            val coreURL = MuHTTPClient.getJsonObject(metaURL)
                .getAsJsonObject("downloads")
                .getAsJsonObject("server")
                .get("url").asString
            return downloadToTemp(coreURL, "mcjeserver-vanilla", onProgress)
        }

        override fun getSettingFiles(): List<String> = emptyList()
    }

    val PAPER = object : MCJEServerType("paper", false, "PaperSpigot", "基于 Spigot 分支的高性能服务端核心") {
        override fun getAvailableVersions(): List<String> =
            // v3 的 /projects/paper 回的是 { project: {...}, versions: { "26.3": ["26.3"], "1.21": ["1.21.11", ...] } }
            MuHTTPClient.getJsonObject(PAPER_API, "versions")
                .entrySet()
                .flatMap { (_, group) -> group.asJsonArray.map(JsonElement::getAsString) }
                .distinct()

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File{
            val raw = MuHTTPClient.getJsonObject("$PAPER_API/versions/$vercode/builds/latest")
                .getAsJsonObject("downloads")
                .getAsJsonObject("server:default")
                .get("url").asString
            return downloadToTemp(raw, "mcjeserver-paper", onProgress)
        }

        override fun getSettingFiles(): List<String> = emptyList()
    }

    val FOLIA = object : MCJEServerType("folia", false, "Folia", "基于 PaperSpigot 的多线程高性能服务器端核心") {
        override fun getAvailableVersions(): List<String> =
            MuHTTPClient.getJsonObject(FOLIA_API, "versions")
                .entrySet()
                .flatMap { (_, group) -> group.asJsonArray.map(JsonElement::getAsString) }
                .distinct()

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File {
            val raw = MuHTTPClient.getJsonObject("$FOLIA_API/versions/$vercode/builds/latest")
                .getAsJsonObject("downloads")
                .getAsJsonObject("server:default")
                .get("url").asString
            return downloadToTemp(raw, "mcjeserver-folia", onProgress)
        }

        override fun getSettingFiles(): List<String> = emptyList() // todo: Folia Server Specified Setting File Structure
    }

    val LEAVES = object : MCJEServerType("leaves", false, "Leaves", "一个适用于生电服务器的服务端核心") {
        override fun getAvailableVersions(): List<String> =
            MuHTTPClient.getJsonArray(LEAVES_API, "versions")
                .map { it.asString }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File {
            // /versions/{ver} 回的是 { builds: [1, 2, 3, ...] }，取最后一个 build
            val latestBuild = MuHTTPClient.getJsonObject("$LEAVES_API/versions/$vercode")
                .getAsJsonArray("builds").last().asInt
            // 注意：v2 的 build 详情里 downloads.application **只有 name 与 sha256，没有 url**
            // （2026-12-08 踩过：照 Paper 的写法取 "url" 拿到 null，报 getAsString() is null）
            // jar 直接挂在 `.../builds/{build}/downloads/application` 上，拼出来即可
            val raw = "$LEAVES_API/versions/$vercode/builds/$latestBuild/downloads/application"
            return downloadToTemp(raw, "mcjeserver-leaves", onProgress)
        }

        override fun getSettingFiles(): List<String> = emptyList()
    }

    val UNKNOWN = object : MCJEServerType("unknown", false, "Unknown", "未知") {
        override fun getAvailableVersions(): List<String> = emptyList()
        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File {
            err("StandardMCJEServerTypeURLFetcher", "UNKNOWN SERVER TYPE IS NOT SUPPORTED!")
            throw UnsupportedOperationException()
        }
        override fun getSettingFiles(): List<String> = emptyList()
    }
}
