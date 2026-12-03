package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.JsonElement
import me.mucloud.application.mk.serverlauncher.mucore.external.MuHTTPClient
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.err
import java.io.File
import java.net.URL

object StandardMCJEServerTypes {

    private const val MOJANG_VERSION_MANIFEST = "https://launchermeta.mojang.com/mc/game/version_manifest.json"
    private const val PAPER_API = "https://fill.papermc.io/v3/projects/paper"
    private const val FOLIA_API = "https://fill.papermc.io/v3/projects/folia"
    private const val LEAVES_API = "https://api.leavesmc.org/v2/projects/leaves"

    private fun downloadToTemp(url: String, prefix: String): File {
        val dir = File("cache")
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, "$prefix-core.jar")
        URL(url).openStream().use { input ->
            target.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return target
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

        override fun getCoreFile(vercode: String): File {
            val targetURL: String? = tmpMeta[vercode]
            check(!targetURL.isNullOrBlank()) {
                err("StandardMCJEServerTypeURLFetcher", "Core file \"$vercode\" does not exist.")
            }
            return downloadToTemp(targetURL, "mcjeserver-vanilla")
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

        override fun getCoreFile(vercode: String): File{
            val raw = MuHTTPClient.getJsonObject("$PAPER_API/versions/$vercode/builds/latest")
                .getAsJsonObject("downloads")
                .getAsJsonObject("server:default")
                .get("url").asString
            return downloadToTemp(raw, "mcjeserver-paper")
        }

        override fun getSettingFiles(): List<String> = emptyList()
    }

    val FOLIA = object : MCJEServerType("folia", false, "Folia", "基于 PaperSpigot 的多线程高性能服务器端核心") {
        override fun getAvailableVersions(): List<String> =
            MuHTTPClient.getJsonObject(FOLIA_API, "versions")
                .entrySet()
                .flatMap { (_, group) -> group.asJsonArray.map(JsonElement::getAsString) }
                .distinct()

        override fun getCoreFile(vercode: String): File {
            val raw = MuHTTPClient.getJsonObject("$FOLIA_API/versions/$vercode/builds/latest")
                .getAsJsonObject("downloads")
                .getAsJsonObject("server:default")
                .get("url").asString
            return downloadToTemp(raw, "mcjeserver-folia")
        }

        override fun getSettingFiles(): List<String> = emptyList() // todo: Folia Server Specified Setting File Structure
    }

    val LEAVES = object : MCJEServerType("leaves", false, "Leaves", "一个适用于生电服务器的服务端核心") {
        override fun getAvailableVersions(): List<String> =
            MuHTTPClient.getJsonArray(LEAVES_API, "versions")
                .map { it.asString }

        override fun getCoreFile(vercode: String): File {
            // /versions/{ver} 回的是 { builds: [1, 2, 3, ...] }，取最后一个 build 再问下载地址
            val latestBuild = MuHTTPClient.getJsonObject("$LEAVES_API/versions/$vercode")
                .getAsJsonArray("builds").last().asInt
            val raw = MuHTTPClient.getJsonObject("$LEAVES_API/versions/$vercode/builds/$latestBuild")
                .getAsJsonObject("downloads")
                .getAsJsonObject("application")
                .get("url").asString
            return downloadToTemp(raw, "mcjeserver-leaves")
        }

        override fun getSettingFiles(): List<String> = emptyList()
    }

    val UNKNOWN = object : MCJEServerType("unknown", false, "Unknown", "未知") {
        override fun getAvailableVersions(): List<String> = emptyList()
        override fun getCoreFile(vercode: String): File {
            err("StandardMCJEServerTypeURLFetcher", "UNKNOWN SERVER TYPE IS NOT SUPPORTED!")
            throw UnsupportedOperationException()
        }
        override fun getSettingFiles(): List<String> = emptyList()
    }
}
