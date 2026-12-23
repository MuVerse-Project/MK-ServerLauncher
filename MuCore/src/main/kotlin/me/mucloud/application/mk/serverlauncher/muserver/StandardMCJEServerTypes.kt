package me.mucloud.application.mk.serverlauncher.muserver

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import me.mucloud.application.mk.serverlauncher.mucore.MuAppDir
import me.mucloud.application.mk.serverlauncher.mucore.external.MuHTTPClient
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.err
import me.mucloud.application.mk.serverlauncher.mucore.external.MuLogger.warn
import java.io.File
import java.net.URL

object StandardMCJEServerTypes {

    private const val MOJANG_VERSION_MANIFEST = "https://launchermeta.mojang.com/mc/game/version_manifest.json"
    private const val PAPER_API = "https://fill.papermc.io/v3/projects/paper"
    private const val FOLIA_API = "https://fill.papermc.io/v3/projects/folia"
    private const val LEAVES_API = "https://api.leavesmc.org/v2/projects/leaves"

    /** Forge 的 promotion 表（`1.21.1-latest -> 52.1.22`），与文件站点同域名，maven 上那份是 404 */
    private const val FORGE_PROMOTIONS = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"
    /** Forge maven 根，installer 是 `{root}/{mc}-{forge}/{mc}-{forge}-installer.jar` */
    private const val FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge"
    /** NeoForge maven 根，installer 是 `{root}/{ver}/neoforge-{ver}-installer.jar` */
    private const val NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/neoforge"
    /** Spigot 的版本目录（HTML 索引）与 BuildTools */
    private const val SPIGOT_VERSIONS = "https://hub.spigotmc.org/versions/"
    private const val BUILDTOOLS_URL = "https://hub.spigotmc.org/jenkins/job/BuildTools/lastSuccessfulBuild/artifact/target/BuildTools.jar"
    /** Fabric meta：games / loader / installer 三张表都在同一个 base 下 */
    private const val FABRIC_META = "https://meta.fabricmc.net/v2/versions"
    /** Arclight 官网发布站（前端 SPA，API 在 files.hypoglycemia.icu，旧 api.arclight.mc.rs 已 DNS 失效） */
    private const val ARCLIGHT_FILES = "https://files.hypoglycemia.icu/v1/files/arclight"
    /** Arclight 的 MC 版本目录（每个 name 是一个 MC 版本） */
    private const val ARCLIGHT_MC_ROOT = "$ARCLIGHT_FILES/minecraft"
    /** 列表请求间隔：同一个 MC 版本要查两次 loaders，别把发布站打急 */
    private const val ARCLIGHT_LISTING_TTL_MS = 60 * 60 * 1000L

    /**
     * 下载核心到缓存目录。
     *
     * `onProgress(已下载, 总字节)` 一路透传给 [MuHTTPClient.downloadFile]；
     * 缓存目录改走 `MuAppDir`（以前是 `File("cache")`，从哪儿启动就落在哪儿）；下载中途失败会把半截文件删掉。
     *
     * @param ext 落盘扩展名，默认 `.jar`；installer / BuildTools 这类"要跑的不是 core"仍落成 jar
     */
    private fun downloadToTemp(
        url: String,
        prefix: String,
        onProgress: (Long, Long) -> Unit,
        ext: String = "jar",
    ): File {
        val dir = MuAppDir.root.resolve("cache").toFile()
        dir.mkdirs()
        val target = File(dir, "$prefix-core.$ext")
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

    /**
     * Forge（模组端）。
     *
     * 版本列表走 promotions_slim.json：`promos` 里是 `"1.21.1-latest": "52.1.22"` 这种对，
     * 把 MC 版本与 Forge 版本拼成 `1.21.1-52.1.22` 一个 vercode。
     * 下载的是 installer（`{maven}/{mc}-{forge}/{mc}-{forge}-installer.jar`），
     * 创建流程里再跑 `--installServer`，产物是 `libraries/net/minecraftforge/forge/.../forge-*-server.jar`。
     *
     * @since VoidLand V0 | DEV.3
     */
    val FORGE = object : MCJEServerType("forge", true, "Forge", "Forge 模组端服务端（installer 安装）") {
        /** 1.21 线可解析：promos 里 1.21 / 1.21.x 都是 `mc-forge` 形式，同走 maven */
        override fun getAvailableVersions(): List<String> = runCatching {
            val promos = MuHTTPClient.getJsonObject(FORGE_PROMOTIONS).getAsJsonObject("promos")
            promos.entrySet()
                .mapNotNull { (k, v) ->
                    if (!k.endsWith("-latest")) return@mapNotNull null
                    val mc = k.removeSuffix("-latest")
                    val forge = runCatching { v.asString }.getOrNull() ?: return@mapNotNull null
                    "$mc-$forge"
                }
                .distinct()
                // 只留 1.21.x 线：promos 里还有 1.1 ~ 1.19 的老版本，它们没有 installer 这条路
                .filter { it.startsWith("1.21") }
        }.getOrElse { e ->
            err("StandardMCJEServerTypeURLFetcher", "Fetch Forge versions failed: ${e.message}")
            throw e
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File {
            val url = "$FORGE_MAVEN/${vercode}/forge-${vercode}-installer.jar"
            return downloadToTemp(url, "mcjeserver-forge-installer", onProgress)
        }

        override fun getInstallSteps(
            serverDir: File,
            coreFile: File,
            vercode: String,
            javaExec: String,
        ): List<InstallStep> = listOf(
            InstallStep(
                label = "安装 Forge $vercode（installer --installServer）",
                command = listOf(javaExec, "-jar", coreFile.absolutePath, "--installServer", serverDir.absolutePath),
            )
        )

        /**
         * installer 产物在 `libraries/net/minecraftforge/forge/<ver>/forge-<ver>-server.jar`。
         *
         * 老版本（1.12~1.16）会多一层 `-universal` 后缀，这里先精确名、再按 glob 兜底；
         * 找不到就把 installer 当核心交回去，让启动阶段自己报 Invalid jarfile，而不是空指针。
         */
        override fun locateCoreArtifact(serverDir: File, coreFile: File, vercode: String): File {
            val lib = serverDir.resolve("libraries/net/minecraftforge/forge")
            val exact = lib.resolve("$vercode/forge-$vercode-server.jar")
            if (exact.isFile) return exact

            val dirs: List<File> = lib.listFiles { f -> f.isDirectory }?.toList().orEmpty()
            val candidates: List<File> = dirs
                .flatMap { dir ->
                    dir.listFiles { f -> f.isFile && f.name.contains("server") && f.name.endsWith(".jar") }?.toList().orEmpty()
                }
                .sortedByDescending { it.lastModified() }
            candidates.firstOrNull()?.let { return it }

            warn("StandardMCJEServerTypeURLFetcher", "Forge server jar not found under $lib, fallback to ${coreFile.name}")
            return coreFile
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun getModDirectory(): String = "mods"
        override fun requiresLocalBuild(): Boolean = true
    }

    /**
     * NeoForge（模组端）。
     *
     * 版本列表走 maven-metadata.xml 的 `<version>` 列表；NeoForge 的版本号自己就是 MC 对应的
     * 分支（`21.1.x` 是 1.21.1），所以 vercode 直接用 maven 版本号，不再拼 MC 号。
     * 只留正式版 + 21.1.x 线：`-beta` / `-alpha` 和 20.x 老线都不给选。
     *
     * @since VoidLand V0 | DEV.3
     */
    val NEOFORGE = object : MCJEServerType("neoforge", true, "NeoForge", "NeoForge 模组端服务端（installer 安装）") {
        private val VERSION_RE = Regex("""<version>([^<]+)</version>""")

        override fun getAvailableVersions(): List<String> = runCatching {
            val metadata = MuHTTPClient.getText("$NEOFORGE_MAVEN/maven-metadata.xml")
            VERSION_RE.findAll(metadata)
                .map { it.groupValues[1].trim() }
                .filter { v -> v.startsWith("21.1.") && !v.contains("-") }
                .distinct()
                .toList()
        }.getOrElse { e ->
            err("StandardMCJEServerTypeURLFetcher", "Fetch NeoForge versions failed: ${e.message}")
            throw e
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File {
            val url = "$NEOFORGE_MAVEN/$vercode/neoforge-$vercode-installer.jar"
            return downloadToTemp(url, "mcjeserver-neoforge-installer", onProgress)
        }

        override fun getInstallSteps(
            serverDir: File,
            coreFile: File,
            vercode: String,
            javaExec: String,
        ): List<InstallStep> = listOf(
            InstallStep(
                label = "安装 NeoForge $vercode（installer --installServer）",
                command = listOf(javaExec, "-jar", coreFile.absolutePath, "--installServer", serverDir.absolutePath),
            )
        )

        /**
         * installer 产物在 `libraries/net/neoforged/neoforge/<ver>/neoforge-<ver>-server.jar`。
         */
        override fun locateCoreArtifact(serverDir: File, coreFile: File, vercode: String): File {
            val lib = serverDir.resolve("libraries/net/neoforged/neoforge")
            val exact = lib.resolve("$vercode/neoforge-$vercode-server.jar")
            if (exact.isFile) return exact

            val dirs: List<File> = lib.listFiles { f -> f.isDirectory }?.toList().orEmpty()
            val candidates: List<File> = dirs
                .flatMap { dir ->
                    dir.listFiles { f -> f.isFile && f.name.contains("server") && f.name.endsWith(".jar") }?.toList().orEmpty()
                }
                .sortedByDescending { it.lastModified() }
            candidates.firstOrNull()?.let { return it }

            warn("StandardMCJEServerTypeURLFetcher", "NeoForge server jar not found under $lib, fallback to ${coreFile.name}")
            return coreFile
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun getModDirectory(): String = "mods"
        override fun requiresLocalBuild(): Boolean = true
    }

    /**
     * Spigot（本地编译）。
     *
     * 不像 Paper 那样有现成 jar：BuildTools 在本地拉源码、用 Gradle 编出 `spigot-<ver>.jar`。
     * 版本列表是 hub.spigotmc.org/versions/ 的目录索引 HTML（`1.21.1.json` 这种链接），
     * 所以从 HTML 里正则抽版本号，**不假设有 JSON API**。
     *
     * @since VoidLand V0 | DEV.3
     */
    val SPIGOT = object : MCJEServerType("spigot", false, "Spigot", "Spigot 服务端（BuildTools 本地编译）") {
        private val VERSION_LINK_RE = Regex("""href="([0-9]+(?:\.[0-9]+)+)\.json"""")

        override fun getAvailableVersions(): List<String> = runCatching {
            val html = MuHTTPClient.getText(SPIGOT_VERSIONS)
            VERSION_LINK_RE.findAll(html)
                .map { it.groupValues[1] }
                .distinct()
                .toList()
        }.getOrElse { e ->
            err("StandardMCJEServerTypeURLFetcher", "Fetch Spigot versions failed: ${e.message}")
            throw e
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File =
            // 下载的不是核心，是 BuildTools；建出来跑 java -jar BuildTools.jar --rev <ver>
            downloadToTemp(BUILDTOOLS_URL, "mcjeserver-spigot-buildtools", onProgress)

        override fun getInstallSteps(
            serverDir: File,
            coreFile: File,
            vercode: String,
            javaExec: String,
        ): List<InstallStep> = listOf(
            InstallStep(
                label = "编译 Spigot $vercode（BuildTools，约需几分钟）",
                command = listOf(
                    javaExec,
                    "-jar", coreFile.absolutePath,
                    "--rev", vercode,
                    "--output-dir", serverDir.absolutePath,
                ),
            )
        )

        /**
         * 产物是 `spigot-<ver>.jar`（落在 serverDir，由 BuildTools 自己拷过来）。
         * 先按版本名精确找，再 glob `spigot-*.jar` 取最新，去掉 `-sources` / `-javadoc`。
         */
        override fun locateCoreArtifact(serverDir: File, coreFile: File, vercode: String): File {
            val exact = serverDir.resolve("spigot-$vercode.jar")
            if (exact.isFile) return exact

            val candidates = serverDir.listFiles { f ->
                f.isFile && f.name.startsWith("spigot-") && f.name.endsWith(".jar") &&
                        !f.name.contains("-sources") && !f.name.contains("-javadoc")
            }.orEmpty().sortedByDescending { it.lastModified() }
            candidates.firstOrNull()?.let { return it }

            warn("StandardMCJEServerTypeURLFetcher", "Spigot jar not found under $serverDir, fallback to ${coreFile.name}")
            return coreFile
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun requiresLocalBuild(): Boolean = true
    }

    /**
     * Fabric（模组端）。
     *
     * 没有 installer 这一步：meta 的 `.../loader/{mc}/{loader}/{installer}/server/jar` 直接就是
     * 可启动的 server jar（launch jar 里带内置 installer）。vercode 是 `<mc>+<loader>` 组合键。
     *
     * @since VoidLand V0 | DEV.3
     */
    val FABRIC = object : MCJEServerType("fabric", true, "Fabric", "Fabric 模组端服务端（轻量加载器，直接下 jar）") {
        val latestLoader: String
            get() = runCatching {
                MuHTTPClient.getJsonArray("$FABRIC_META/loader")
                    .firstOrNull { runCatching { it.asJsonObject.get("stable").asBoolean }.getOrDefault(false) }
                    ?.asJsonObject?.get("version")?.asString
                    ?: error("no stable Fabric loader found")
            }.getOrElse { e ->
                err("StandardMCJEServerTypeURLFetcher", "Fetch Fabric loader versions failed: ${e.message}")
                throw e
            }

        val latestInstaller: String
            get() = runCatching {
                MuHTTPClient.getJsonArray("$FABRIC_META/installer")
                    .firstOrNull { runCatching { it.asJsonObject.get("stable").asBoolean }.getOrDefault(false) }
                    ?.asJsonObject?.get("version")?.asString
                    ?: error("no stable Fabric installer found")
            }.getOrElse { e ->
                err("StandardMCJEServerTypeURLFetcher", "Fetch Fabric installer versions failed: ${e.message}")
                throw e
            }

        override fun getAvailableVersions(): List<String> = runCatching {
            val loader = latestLoader
            MuHTTPClient.getJsonArray("$FABRIC_META/game")
                .filter { runCatching { it.asJsonObject.get("stable").asBoolean }.getOrDefault(false) }
                .map { "${it.asJsonObject.get("version").asString}+$loader" }
                .distinct()
        }.getOrElse { e ->
            err("StandardMCJEServerTypeURLFetcher", "Fetch Fabric versions failed: ${e.message}")
            throw e
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File = runCatching {
            // vercode 是 `<mc>+<loader>`；loader 部分若被别处改过，以组合键为准
            val parts = vercode.split("+", limit = 2)
            check(parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                err("StandardMCJEServerTypeURLFetcher", "Invalid Fabric vercode: \"$vercode\" (expect <mc>+<loader>)")
            }
            val (mc, loader) = parts
            val installer = latestInstaller
            val url = "$FABRIC_META/loader/$mc/$loader/$installer/server/jar"
            downloadToTemp(url, "mcjeserver-fabric", onProgress)
        }.getOrElse { e ->
            err("StandardMCJEServerTypeURLFetcher", "Resolve Fabric core failed ($vercode): ${e.message}")
            throw e
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun getModDirectory(): String = "mods"
    }

    /**
     * Arclight 两个底座共用的一套解析/下载逻辑。
     *
     * 发布站是 `files.hypoglycemia.icu` 的三层目录树（官网前端 SPA 的接口在 main.js 里）：
     * - `GET /v1/files/arclight/minecraft` → `{ files: [{ name: "1.21", ... }] }` 列出 MC 版本
     * - `GET /v1/files/arclight/minecraft/{mc}/loaders` → `{ files: [{ name: "forge"|"neoforge"|"fabric", link, ... }] }`
     * - `GET {loaderDirLink}/versions-snapshot` → `{ files: [{ name: "1.0.2-SNAPSHOT-a3e2991", permlink, link, ... }] }`
     *
     * 注意 `link` 是 404 的（`/v1/files/.../versions-snapshot/<name>` 是目录不是对象），
     * 真正能下的是 `permlink`（`/v1/objects/{sha1}`，回 200 application/octet-stream，是 jar）。
     *
     * vercode 是 `<mc>+<loader>+<build>`；两个类型只差 loader 过滤与下载前缀，解析逻辑共用 [ArclightBase]。
     */
    open class ArclightBase(
        id: String,
        name: String,
        desc: String,
        private val loader: String,
    ) : MCJEServerType(id, true, name, desc) {
        private val PROBE_LOG = "StandardMCJEServerTypeURLFetcher"

        /** mc -> 该 MC 版本下该 loader 的构建列表，整体缓存 1 小时（列表里每个 mc 要打两次请求） */
        @Volatile
        private var versionsCache: Pair<Long, List<String>>? = null

        /** (mc+build) -> permlink，下载时再查一次并缓存，避免列表和下载各打一次 */
        @Volatile
        private var objectCache: Map<String, String> = emptyMap()

        private fun fetchFileList(url: String): List<JsonObject> =
            MuHTTPClient.getJsonObject(url).get("files").asJsonArray
                .filterIsInstance<JsonObject>()

        private fun fileField(obj: JsonObject, key: String): String? =
            obj.get(key)?.let { runCatching { it.asString }.getOrNull() }

        override fun getAvailableVersions(): List<String> = runCatching {
            versionsCache?.let { (at, list) ->
                if (System.currentTimeMillis() - at < ARCLIGHT_LISTING_TTL_MS) return list
            }
            val mcs = fetchFileList(ARCLIGHT_MC_ROOT)
                .mapNotNull { fileField(it, "name") }
                .filter { it.isNotBlank() }
            val out = mutableListOf<String>()
            for (mc in mcs) {
                val loaderObj = runCatching { fetchFileList("$ARCLIGHT_MC_ROOT/$mc/loaders") }
                    .getOrNull()?.firstOrNull { fileField(it, "name") == loader } ?: continue
                val loaderDir = fileField(loaderObj, "link") ?: continue
                val builds = runCatching { fetchFileList("$loaderDir/versions-snapshot") }.getOrNull() ?: continue
                for (b in builds) {
                    val build = fileField(b, "name") ?: continue
                    out += "$mc+$loader+$build"
                }
            }
            val list = out.distinct()
            versionsCache = System.currentTimeMillis() to list
            list
        }.getOrElse { e ->
            err(PROBE_LOG, "Fetch Arclight($loader) versions failed: ${e.message}")
            emptyList()
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File = runCatching {
            val parts = vercode.split("+")
            check(parts.size == 3 && parts[0].isNotBlank() && parts[2].isNotBlank()) {
                err(PROBE_LOG, "Invalid Arclight vercode: \"$vercode\" (expect <mc>+<loader>+<build>)")
            }
            val (mc, verLoader, build) = parts
            check(verLoader == loader) {
                err(PROBE_LOG, "Arclight loader mismatch: \"$vercode\" for $loader")
            }
            val key = "$mc+$build"
            val permlink = objectCache[key] ?: run {
                val loaderObj = fetchFileList("$ARCLIGHT_MC_ROOT/$mc/loaders")
                    .firstOrNull { fileField(it, "name") == loader }
                    ?: error("Arclight loader $loader not found for $mc")
                val loaderDir = fileField(loaderObj, "link") ?: error("Arclight loader dir link missing for $mc/$loader")
                val builds = fetchFileList("$loaderDir/versions-snapshot")
                val obj = builds.firstOrNull { fileField(it, "name") == build }
                    ?: error("Arclight build not found: $vercode")
                val link = fileField(obj, "permlink") ?: fileField(obj, "link")
                    ?: error("Arclight build $build has no download link")
                objectCache = objectCache + (key to link)
                link
            }
            downloadToTemp(permlink, "mcjeserver-arclight-$loader", onProgress)
        }.getOrElse { e ->
            err(PROBE_LOG, "Resolve Arclight($loader) core failed ($vercode): ${e.message}")
            throw e
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun getModDirectory(): String = "mods"
    }

    /**
     * Arclight（NeoForge/Forge + Bukkit 混合端）。
     *
     * 发布站 API（同源于官网 arclight.izzel.io 的 SPA：
     * `GET {ARCLIGHT_MC_ROOT}` → MC 列表；`GET {mc}/loaders` → loader 列表；
     * `GET {loaderDirLink}/versions-snapshot` → 构建列表，`permlink` 才是可下的 jar）。
     * 旧 api.arclight.mc.rs 已 DNS 失效，全部 runCatching，不硬编码版本号。
     */
    val ARCLIGHT = ArclightBase("arclight", "Arclight", "Arclight 混合端服务端（NeoForge/Forge + Bukkit，直接下 jar）", "forge")

    /** Arclight 的 Fabric 底座，和 Forge 底座同源发布站，只筛 `loaders/fabric`。 */
    val ARCLIGHT_FABRIC = ArclightBase("arclight-fabric", "Arclight Fabric", "Arclight 混合端服务端（Fabric + Bukkit，直接下 jar）", "fabric")

    /**
     * CatServer（Forge + Bukkit 混合端）。
     *
     * 官网 https://catserver.moe 已 301 到 https://catmc.org，下载入口**只**挂在 catserver.moe
     * （主站首页 `https://catmc.org/` 列出的就是这些直链），所以先 GET 首页把版本列表抠出来：
     *
     * - 主版本（首页第一段 Minecraft 行）的 Download 是 `.../download/universal`，不带版号，vercode 用 `latest`
     * - 其它版本是 `/download/catserver_<ver>` 这种相对链接，vercode 直接用其中的 `<ver>`
     *
     * 没有 JSON API：`/download/ume`（Unknown version）、`/api/download`（404）、
     * `download.catserver.moe`（DNS 不存在）全部废掉，不硬编码任何版本号或直链。
     * 解析一律 `runCatching`，失败就返回空版本 / 抛错，同 ARCLIGHT。
     */
    val CATSERVER = object : MCJEServerType("catserver", true, "CatServer", "CatServer 混合端服务端（Forge + Bukkit，直接下 jar）") {
        private val PROBE_LOG = "StandardMCJEServerTypeURLFetcher"
        private val HOME = "https://catmc.org/"

        @Volatile
        private var cache: Map<String, String>? = null

        /** 从首页抠 `vercode -> 下载 URL`；抓不到就返回 null 并记 log */
        private fun resolve(): Map<String, String>? {
            cache?.let { return it }
            val html = runCatching { MuHTTPClient.getText(HOME) }.getOrElse { e ->
                err(PROBE_LOG, "Fetch CatServer home failed: ${e.message}")
                return null
            }
            val map = LinkedHashMap<String, String>()
            // 版本块：`Minecraft: 1.12.2` 紧随的 Download 链接
            val mc = Regex("""Minecraft:\s*([0-9][0-9.]*)""")
            val link = Regex("""href="([^"]*?/download/[^"]+)"""")
            for (m in mc.findAll(html)) {
                val tail = html.substring(m.range.last + 1, minOf(html.length, m.range.last + 700))
                val href = link.find(tail)?.groupValues?.getOrNull(1) ?: continue
                val path = href.substringAfter("/download/", "")
                if (path.isBlank()) continue
                val ver = if (path == "universal") "latest" else path.removePrefix("catserver_")
                val url = if (href.startsWith("http")) href else "https://catserver.moe/download/$path"
                if (ver.isNotBlank()) map.putIfAbsent(ver, url)
            }
            if (map.isEmpty()) {
                err(PROBE_LOG, "CatServer home parsed 0 versions, skipping CATSERVER type")
                return null
            }
            cache = map
            return map
        }

        override fun getAvailableVersions(): List<String> = runCatching {
            resolve()?.keys?.toList() ?: emptyList()
        }.getOrElse { e ->
            err(PROBE_LOG, "Fetch CatServer versions failed: ${e.message}")
            emptyList()
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File = runCatching {
            val map = resolve() ?: error("CatServer home unavailable")
            val url = map[vercode] ?: error("CatServer version not found: $vercode")
            downloadToTemp(url, "mcjeserver-catserver", onProgress)
        }.getOrElse { e ->
            err(PROBE_LOG, "Resolve CatServer core failed ($vercode): ${e.message}")
            throw e
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun getModDirectory(): String = "mods"
    }

    /**
     * Mohist（Forge + Bukkit 混合端，上游已停止维护）。
     *
     * 旧 `https://mohistmc.com/api/v2/...` 已 410（回「This API was removed. Use https://api.mohistmc.com」），
     * 现用 `https://api.mohistmc.com`：
     * - 版本表：`GET /project/mohist/versions` → `[{ "name": "1.20.1" }, ...]`
     * - 下载：`GET /project/mohist/{ver}/builds/latest/download` → 302 到 builds-raw 的 jar
     *
     * 下载 URL 是带重定向的 GET（[MuHTTPClient.downloadFile] 默认跟随重定向），
     * 解析一律 `runCatching`，端点全挂就空版本 / 抛错，不硬编码 build 号。
     */
    val MOHIST = object : MCJEServerType("mohist", true, "Mohist", "Mohist 混合端服务端（Forge + Bukkit，直接下 jar；上游已停止维护）") {
        private val PROBE_LOG = "StandardMCJEServerTypeURLFetcher"
        private val API = "https://api.mohistmc.com/project/mohist"

        @Volatile
        private var versions: List<String>? = null

        private fun resolve(): List<String>? {
            versions?.let { return it }
            val list = runCatching {
                MuHTTPClient.getJsonArray("$API/versions").mapNotNull { el ->
                    runCatching { el.asJsonObject.get("name").asString }.getOrNull()
                }.filter { it.isNotBlank() }.distinct()
            }.getOrElse { e ->
                err(PROBE_LOG, "Fetch Mohist versions failed: ${e.message}")
                return null
            }
            if (list.isEmpty()) {
                err(PROBE_LOG, "Mohist versions endpoint returned no versions, skipping MOHIST type")
                return null
            }
            versions = list
            return list
        }

        override fun getAvailableVersions(): List<String> = runCatching {
            resolve() ?: emptyList()
        }.getOrElse { e ->
            err(PROBE_LOG, "Fetch Mohist versions failed: ${e.message}")
            emptyList()
        }

        override fun getCoreFile(vercode: String, onProgress: (Long, Long) -> Unit): File = runCatching {
            val avail = resolve() ?: error("Mohist versions endpoint unavailable")
            check(avail.contains(vercode)) { "Mohist version not available: $vercode" }
            val url = "$API/$vercode/builds/latest/download"
            downloadToTemp(url, "mcjeserver-mohist", onProgress)
        }.getOrElse { e ->
            err(PROBE_LOG, "Resolve Mohist core failed ($vercode): ${e.message}")
            throw e
        }

        override fun getSettingFiles(): List<String> = emptyList()
        override fun getModDirectory(): String = "mods"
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
