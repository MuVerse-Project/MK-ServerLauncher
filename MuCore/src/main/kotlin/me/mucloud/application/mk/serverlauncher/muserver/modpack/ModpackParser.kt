package me.mucloud.application.mk.serverlauncher.muserver.modpack

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * 整合包解析。
 *
 * 入口 [parse]：识别根目录索引，交给对应格式的解析器，返回统一模型 [ModpackSpec]。
 * 识别优先级 `modrinth.index.json` → `mcbbs.packmeta` → `manifest.json`，避免多索引并存时误判
 * （MCBBS 包里带一份 `manifest.json` 当 CurseForge 兜底下载清单很常见）。
 *
 * 所有失败都抛 [IllegalArgumentException]，`message` 是给人看的中文原因。
 */
object ModpackParser {

    const val MODRINTH_INDEX = "modrinth.index.json"
    const val MCBBS_PACKMETA = "mcbbs.packmeta"
    const val CURSEFORGE_MANIFEST = "manifest.json"

    /** 索引文件大小上限：超过直接判为异常包，避免巨型 JSON 撑爆堆 */
    const val MAX_MANIFEST_BYTES: Long = 32L * 1024 * 1024

    /** 解析阶段遍历 zip 的条目数上限 */
    const val MAX_ZIP_ENTRIES: Int = 20_000

    /** mrpack 覆盖层目录，按覆盖顺序排列：服务端专属覆盖（server-overrides）盖住通用覆盖（overrides） */
    val MODRINTH_OVERRIDES: List<String> = listOf("overrides", "server-overrides")

    /** MCBBS / CurseForge 的覆盖目录 */
    val COMMON_OVERRIDES: List<String> = listOf("overrides")

    /**
     * 解析 zip 并产出统一模型。
     *
     * 安全约束：只接受 `ZipSafe.isSafeRelativePath` 判过的相对路径（mrpack 的 `files[].path`），
     * 索引 JSON 读取有 32MB 上限，zip 条目数有 20,000 上限。
     *
     * @throws IllegalArgumentException 文件不存在、不是 zip、格式无法识别、指定加载器不支持、
     *         路径穿越，或必需字段缺失
     */
    fun parse(zipFile: File): ModpackSpec {
        if (!zipFile.isFile) throw IllegalArgumentException("整合包文件不存在：${zipFile.absolutePath}")

        return try {
            ZipFile(zipFile).use { zip ->
                val entries = zipEntries(zip)
                when {
                    MODRINTH_INDEX in entries -> parseModrinth(zip, entries)
                    MCBBS_PACKMETA in entries -> parseMcbbs(zip, entries)
                    CURSEFORGE_MANIFEST in entries -> parseCurseForge(zip, entries)
                    else -> throw IllegalArgumentException(
                        "无法识别的整合包格式：缺少 $MODRINTH_INDEX / $MCBBS_PACKMETA / $CURSEFORGE_MANIFEST"
                    )
                }
            }
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: java.util.zip.ZipException) {
            throw IllegalArgumentException("不是有效的 zip 整合包：${e.message}", e)
        } catch (e: java.io.IOException) {
            throw IllegalArgumentException("读取整合包失败：${e.message}", e)
        }
    }

    // ------------------------------------------------------------------ Modrinth (mrpack)

    private fun parseModrinth(zip: ZipFile, entries: Set<String>): ModpackSpec {
        val warnings = mutableListOf<String>()
        val root = readJsonObject(zip, MODRINTH_INDEX)

        val formatVersion = root.optLong("formatVersion")
            ?: throw IllegalArgumentException("$MODRINTH_INDEX 缺少 formatVersion")
        if (formatVersion != 1L) {
            throw IllegalArgumentException("不支持的 Modrinth 整合包 formatVersion：$formatVersion（仅支持 1）")
        }

        val name = root.optString("name")
            ?: throw IllegalArgumentException("$MODRINTH_INDEX 缺少 name")
        val versionId = root.optString("versionId") ?: ""

        val deps = root.obj("dependencies")
            ?: throw IllegalArgumentException("$MODRINTH_INDEX 缺少 dependencies")

        val minecraft = deps.optString("minecraft")
            ?: throw IllegalArgumentException("$MODRINTH_INDEX 的 dependencies 缺少 minecraft 版本")

        val loader = resolveModrinthLoader(deps, warnings)

        val files = mutableListOf<ModpackFileEntry>()
        val rootFiles = root.arr("files") ?: JsonArray()
        for ((idx, el) in rootFiles.withIndex()) {
            if (!el.isJsonObject) {
                warnings += "files[$idx] 不是对象，已跳过"
                continue
            }
            val f = el.asJsonObject
            val rawPath = f.optString("path")
                ?: throw IllegalArgumentException("files[$idx] 缺少 path")
            val target = ZipSafe.normalizeRelativePath(rawPath)
                ?: throw IllegalArgumentException("files[$idx] 的 path 不安全，已拒绝：$rawPath")

            // env.server == "unsupported"：客户端专用文件，服务端上下文不需要
            val serverEnv = f.obj("env")?.optString("server")
            if (serverEnv == "unsupported") {
                warnings += "跳过客户端专用文件（env.server=unsupported）：$target"
                continue
            }

            val downloads = f.arr("downloads")?.mapNotNull { runCatching { it.asString }.getOrNull() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            if (downloads.isEmpty()) {
                throw IllegalArgumentException("files[$idx]（$target）缺少 downloads 下载地址")
            }

            val hashes = f.obj("hashes")
            files += ModpackFileEntry(
                source = ModpackFileSource.DIRECT,
                target = target,
                url = downloads.first(),
                urls = downloads,
                hashes = ModpackFileHashes(
                    sha1 = hashes?.optString("sha1"),
                    sha512 = hashes?.optString("sha512"),
                ),
                size = f.optLong("fileSize"),
            )
        }

        val typeId = typeIdOf(loader.kind)
        return ModpackSpec(
            format = ModpackFormat.MODRINTH,
            name = name,
            version = versionId.ifBlank { null },
            author = null,
            description = null,
            minecraft = minecraft,
            loader = loader,
            typeId = typeId,
            vercode = vercodeOf(loader.kind, minecraft, loader.version),
            files = files,
            overridesLayers = MODRINTH_OVERRIDES,
            curseFileCount = 0,
            warnings = warnings,
        )
    }

    /**
     * 从 mrpack 的 `dependencies` 里挑加载器。
     *
     * 优先级 forge → neoforge → fabric-loader → quilt-loader；多个非官方加载器并存时取靠前的并记 warning。
     * Quilt 直接拒绝（本版不做 Quilt）。
     */
    private fun resolveModrinthLoader(deps: JsonObject, warnings: MutableList<String>): LoaderSpec {
        val found = mutableListOf<Pair<ModpackLoaderKind, String>>()
        deps.optString("forge")?.let { found += ModpackLoaderKind.FORGE to it }
        deps.optString("neoforge")?.let { found += ModpackLoaderKind.NEOFORGE to it }
        deps.optString("fabric-loader")?.let { found += ModpackLoaderKind.FABRIC to it }
        deps.optString("quilt-loader")?.let { found += ModpackLoaderKind.QUILT to it }

        if (found.isEmpty()) return LoaderSpec(ModpackLoaderKind.VANILLA, null)

        // Quilt 优先判死：就算同时写了 fabric-loader 也不给装
        if (found.any { it.first == ModpackLoaderKind.QUILT }) {
            throw IllegalArgumentException("当前不支持 Quilt 加载器")
        }
        if (found.size > 1) {
            warnings += "整合包同时声明了多个加载器（${found.joinToString { it.first.name }}），已采用 ${found.first().first.name}"
        }
        val (kind, version) = found.first()
        return LoaderSpec(kind, version)
    }

    // ------------------------------------------------------------------ MCBBS

    private fun parseMcbbs(zip: ZipFile, entries: Set<String>): ModpackSpec {
        val warnings = mutableListOf<String>()
        val root = readJsonObject(zip, MCBBS_PACKMETA)

        val name = root.optString("name")
            ?: throw IllegalArgumentException("$MCBBS_PACKMETA 缺少 name")
        val version = root.optString("version") ?: ""
        val author = root.optString("author")
        val description = root.optString("description")

        val addons = root.arr("addons")
            ?: throw IllegalArgumentException("$MCBBS_PACKMETA 缺少 addons，无法确定 Minecraft 版本")

        var minecraft: String? = null
        var loader: LoaderSpec? = null
        for (el in addons) {
            if (!el.isJsonObject) continue
            val a = el.asJsonObject
            val id = a.optString("id")?.lowercase() ?: continue
            val ver = a.optString("version")
            when (id) {
                "game" -> minecraft = minecraft ?: ver
                "forge" -> if (loader == null) loader = LoaderSpec(ModpackLoaderKind.FORGE, ver)
                "neoforge" -> if (loader == null) loader = LoaderSpec(ModpackLoaderKind.NEOFORGE, ver)
                "fabric" -> if (loader == null) loader = LoaderSpec(ModpackLoaderKind.FABRIC, ver)
                "quilt" -> throw IllegalArgumentException("当前不支持 Quilt 加载器")
                else -> warnings += "忽略未识别的 addon：$id"
            }
        }

        val mc = minecraft
            ?: throw IllegalArgumentException("$MCBBS_PACKMETA 的 addons 里缺少 id=game 的 Minecraft 版本项")

        // addons 里没写加载器时，若包内还带 manifest.json，从 manifest.mcLoaders 兜底
        if (loader == null && CURSEFORGE_MANIFEST in entries) {
            val manifestLoader = runCatching {
                parseManifestLoader(readJsonObject(zip, CURSEFORGE_MANIFEST), warnings)
            }.getOrNull()
            if (manifestLoader != null && manifestLoader.kind != ModpackLoaderKind.VANILLA) {
                loader = manifestLoader
                warnings += "packmeta 未声明加载器，已从 $CURSEFORGE_MANIFEST 兜底取用 ${manifestLoader.kind.name} ${manifestLoader.version.orEmpty()}"
            }
        }
        val finalLoader = loader ?: LoaderSpec(ModpackLoaderKind.VANILLA, null)

        val files = mutableListOf<ModpackFileEntry>()
        val curseSeen = mutableSetOf<String>()

        /**
         * MCBBS 的 `files[]` 有两种条目：
         * - `addon`（或没写 type 但有 path）：文件直接躺在 zip 的 `overrides/<path>` 里。
         *   这类条目**不**进 [ModpackSpec.files]，因为 overrides 层由阶段 2 整目录解压负责，
         *   再放一条 IN_ARCHIVE 会和覆盖层解压重复写同一目标。这里只校验 zip 里确实存在，记进 warning 供排查。
         * - `curse`：只有 CurseForge 的 projectID/fileID，进 files（source=CURSE）。
         */
        for ((idx, el) in (root.arr("files") ?: JsonArray()).withIndex()) {
            if (!el.isJsonObject) continue
            val f = el.asJsonObject
            val type = f.optString("type")?.lowercase() ?: "addon"
            when (type) {
                "addon" -> {
                    val rawPath = f.optString("path")
                    if (rawPath == null) {
                        warnings += "packmeta files[$idx] 是 addon 但缺少 path，已跳过"
                        continue
                    }
                    val norm = ZipSafe.normalizeRelativePath(rawPath)
                    if (norm == null) {
                        warnings += "packmeta files[$idx] 的 path 不安全，已跳过：$rawPath"
                        continue
                    }
                    val inZip = "overrides/$norm"
                    if (inZip !in entries) {
                        warnings += "packmeta files[$idx] 声明 addon 文件 $norm，但 zip 内没有 $inZip，交给覆盖层解压时可能缺失"
                    }
                }
                "curse" -> {
                    val pid = f.optLong("projectID") ?: f.optLong("projectId") ?: f.optLong("project_id")
                    val fid = f.optLong("fileID") ?: f.optLong("fileId") ?: f.optLong("file_id")
                    if (pid == null || fid == null) {
                        val required = f.optBoolean("required") ?: true
                        val msg = "packmeta files[$idx] 是 curse 条目但缺少 projectID/fileID（projectID=$pid, fileID=$fid）"
                        if (required) throw IllegalArgumentException("$msg，且 required=true")
                        warnings += "$msg，已跳过（required=false）"
                        continue
                    }
                    val key = "$pid:$fid"
                    if (!curseSeen.add(key)) {
                        warnings += "packmeta files[$idx] 的 CurseForge 条目 $key 重复，已去重"
                        continue
                    }
                    files += ModpackFileEntry(
                        source = ModpackFileSource.CURSE,
                        target = "mods/",
                        projectId = pid,
                        fileId = fid,
                        required = f.optBoolean("required") ?: true,
                    )
                }
                else -> warnings += "packmeta files[$idx] 的 type=$type 未识别，已跳过"
            }
        }

        // 没有 curse 项时，若包内带 manifest.json 且其 files 非空，合并为兜底下载清单
        if (curseSeen.isEmpty() && CURSEFORGE_MANIFEST in entries) {
            val manifest = runCatching { readJsonObject(zip, CURSEFORGE_MANIFEST) }.getOrNull()
            val mFiles = manifest?.arr("files")
            if (mFiles != null && mFiles.size() > 0) {
                val merged = parseCurseFiles(mFiles, warnings, "manifest.json")
                val added = merged.filter { e ->
                    val pid = e.projectId ?: return@filter false
                    val fid = e.fileId ?: return@filter false
                    curseSeen.add("$pid:$fid")
                }
                if (added.isNotEmpty()) {
                    files += added
                    warnings += "packmeta 的 files 里没有 CurseForge 项，已合并 $CURSEFORGE_MANIFEST 的 ${added.size} 条下载清单（按 projectID:fileID 去重）"
                }
            }
        }

        val typeId = typeIdOf(finalLoader.kind)
        return ModpackSpec(
            format = ModpackFormat.MCBBS,
            name = name,
            version = version.ifBlank { null },
            author = author,
            description = description,
            minecraft = mc,
            loader = finalLoader,
            typeId = typeId,
            vercode = vercodeOf(finalLoader.kind, mc, finalLoader.version),
            files = files,
            overridesLayers = COMMON_OVERRIDES,
            curseFileCount = files.count { it.source == ModpackFileSource.CURSE },
            warnings = warnings,
        )
    }

    // ------------------------------------------------------------------ CurseForge

    private fun parseCurseForge(zip: ZipFile, entries: Set<String>): ModpackSpec {
        val warnings = mutableListOf<String>()
        val root = readJsonObject(zip, CURSEFORGE_MANIFEST)

        val name = root.optString("name")
            ?: throw IllegalArgumentException("$CURSEFORGE_MANIFEST 缺少 name")
        val version = root.optString("version") ?: ""
        val author = root.optString("author")

        val mcObj = root.obj("minecraft")
            ?: throw IllegalArgumentException("$CURSEFORGE_MANIFEST 缺少 minecraft 对象")
        val mc = mcObj.optString("version")
            ?: throw IllegalArgumentException("$CURSEFORGE_MANIFEST 的 minecraft.version 缺失")

        val loader = parseManifestLoader(root, warnings)

        val files = parseCurseFiles(root.arr("files") ?: JsonArray(), warnings, CURSEFORGE_MANIFEST)

        val typeId = typeIdOf(loader.kind)
        return ModpackSpec(
            format = ModpackFormat.CURSEFORGE,
            name = name,
            version = version.ifBlank { null },
            author = author,
            description = root.optString("description") ?: root.optString("summary"),
            minecraft = mc,
            loader = loader,
            typeId = typeId,
            vercode = vercodeOf(loader.kind, mc, loader.version),
            files = files,
            overridesLayers = COMMON_OVERRIDES,
            curseFileCount = files.count { it.source == ModpackFileSource.CURSE },
            warnings = warnings,
        )
    }

    /**
     * 从 `manifest.json` 的 `minecraft.modLoaders` 解析加载器。
     *
     * 取 `primary == true` 的项，没有则取第一项；`id` 形如 `forge-47.2.0` / `neoforge-21.1.80` /
     * `fabric-0.16.5` / `fabric-loader-0.16.5`。只用第一个 `-` 分割（NeoForge 版本号自身带点号）。
     * Quilt 抛不支持；没有 modLoaders 时视为 vanilla。
     */
    private fun parseManifestLoader(root: JsonObject, warnings: MutableList<String>): LoaderSpec {
        val modLoaders = root.obj("minecraft")?.arr("modLoaders")
        if (modLoaders == null || modLoaders.size() == 0) return LoaderSpec(ModpackLoaderKind.VANILLA, null)

        val objs = modLoaders.filter { it.isJsonObject }.map { it.asJsonObject }
        val picked = objs.firstOrNull { it.optBoolean("primary") == true } ?: objs.firstOrNull()
            ?: return LoaderSpec(ModpackLoaderKind.VANILLA, null)

        val id = picked.optString("id") ?: return LoaderSpec(ModpackLoaderKind.VANILLA, null)
        val rawKind = id.substringBefore('-', missingDelimiterValue = id).lowercase()
        val ver = id.substringAfter('-', missingDelimiterValue = "").ifBlank { null }

        val kind = when (rawKind) {
            "forge" -> ModpackLoaderKind.FORGE
            "neoforge" -> ModpackLoaderKind.NEOFORGE
            "fabric", "fabric-loader" -> ModpackLoaderKind.FABRIC
            "quilt", "quilt-loader" -> throw IllegalArgumentException("当前不支持 Quilt 加载器")
            else -> throw IllegalArgumentException("无法识别的加载器：$id")
        }
        return LoaderSpec(kind, ver)
    }

    /** 解析 CurseForge 风格的 `files[]` 数组（projectID / fileID / required）。 */
    private fun parseCurseFiles(
        arr: JsonArray,
        warnings: MutableList<String>,
        sourceName: String,
    ): List<ModpackFileEntry> {
        val out = mutableListOf<ModpackFileEntry>()
        for ((idx, el) in arr.withIndex()) {
            if (!el.isJsonObject) continue
            val f = el.asJsonObject
            val pid = f.optLong("projectID") ?: f.optLong("projectId")
            val fid = f.optLong("fileID") ?: f.optLong("fileId")
            if (pid == null || fid == null) {
                val required = f.optBoolean("required") ?: true
                val msg = "$sourceName files[$idx] 缺少 projectID/fileID（projectID=$pid, fileID=$fid）"
                if (required) throw IllegalArgumentException(msg)
                warnings += "$msg，已跳过（required=false）"
                continue
            }
            // target 只能定到 mods/ 目录：CurseForge 的真实文件名要等阶段 2 下载响应才知道，
            // 届时按 `target + fileName` 拼成 `mods/<fileName>`。
            out += ModpackFileEntry(
                source = ModpackFileSource.CURSE,
                target = "mods/",
                projectId = pid,
                fileId = fid,
                required = f.optBoolean("required") ?: true,
            )
        }
        return out
    }

    // ------------------------------------------------------------------ mapping

    /** 加载器 → MKSL 的 [me.mucloud.application.mk.serverlauncher.muserver.MCJEServerType.id]。 */
    fun typeIdOf(kind: ModpackLoaderKind): String = when (kind) {
        ModpackLoaderKind.FORGE -> "forge"
        ModpackLoaderKind.NEOFORGE -> "neoforge"
        ModpackLoaderKind.FABRIC -> "fabric"
        ModpackLoaderKind.VANILLA -> "vanilla"
        ModpackLoaderKind.QUILT -> throw IllegalArgumentException("当前不支持 Quilt 加载器")
    }

    /**
     * 加载器 + MC 版本 → MKSL 的 vercode，和 [me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes]
     * 里 `getCoreFile` 实际期望的格式一致：
     * - Forge：`<mc>-<forgeVer>`（`getCoreFile` 拼 `{maven}/{vercode}/forge-{vercode}-installer.jar`）
     * - NeoForge：`<mc>-<neoforgeVer>`（本版统一用 `<mc>-<ver>` 拼；`getCoreFile` 已经能接受，
     *   见 [me.mucloud.application.mk.serverlauncher.muserver.StandardMCJEServerTypes.NEOFORGE]）
     * - Fabric：`<mc>+<loaderVer>`（`getCoreFile` 按 `+` 拆成 mc 与 loader）
     * - Vanilla：`<mc>`
     */
    fun vercodeOf(kind: ModpackLoaderKind, minecraft: String, loaderVersion: String?): String = when (kind) {
        ModpackLoaderKind.FORGE ->
            if (loaderVersion.isNullOrBlank()) minecraft else "$minecraft-$loaderVersion"
        ModpackLoaderKind.NEOFORGE ->
            // StandardMCJEServerTypes.kt 的 NeoForge 注释明确「vercode 直接用 maven 版本号，不再拼 MC 号」
            // 例如 21.1.80 对应 1.21.1、47.1.105 对应 1.20.1
            if (loaderVersion.isNullOrBlank()) minecraft else loaderVersion
        ModpackLoaderKind.FABRIC ->
            if (loaderVersion.isNullOrBlank()) minecraft else "$minecraft+$loaderVersion"
        ModpackLoaderKind.VANILLA -> minecraft
        ModpackLoaderKind.QUILT -> throw IllegalArgumentException("当前不支持 Quilt 加载器")
    }

    // ------------------------------------------------------------------ JSON plumbing

    private fun readJsonObject(zip: ZipFile, name: String): JsonObject {
        val entry = zip.getEntry(name) ?: throw IllegalArgumentException("压缩包内缺少 $name")
        val text = zip.getInputStream(entry).use { readLimited(it, name) }.removePrefix("\uFEFF")
        return try {
            val el = JsonParser.parseString(text)
            if (!el.isJsonObject) throw IllegalArgumentException("$name 的顶层不是 JSON 对象")
            el.asJsonObject
        } catch (e: com.google.gson.JsonParseException) {
            throw IllegalArgumentException("$name 不是合法的 JSON：${e.message}", e)
        }
    }

    private fun readLimited(input: InputStream, name: String): String {
        val buf = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0L
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            total += n
            if (total > MAX_MANIFEST_BYTES) {
                throw IllegalArgumentException("$name 超过大小上限（${MAX_MANIFEST_BYTES / 1024 / 1024}MB）")
            }
            buf.write(chunk, 0, n)
        }
        return buf.toString(Charsets.UTF_8)
    }

    private fun zipEntries(zip: ZipFile): Set<String> {
        val out = LinkedHashSet<String>()
        val it = zip.entries()
        var count = 0
        while (it.hasMoreElements()) {
            val e = it.nextElement()
            if (++count > MAX_ZIP_ENTRIES) {
                throw IllegalArgumentException("整合包条目数超过上限（$MAX_ZIP_ENTRIES），拒绝解析")
            }
            if (e.isDirectory) continue
            out += e.name
        }
        return out
    }

    /** JSON 字段宽松读取：数字 / 字符串都收，空串视为缺失。 */
    private fun JsonObject.optString(key: String): String? =
        get(key)?.takeIf { !it.isJsonNull }?.let { el -> runCatching { el.asString }.getOrNull() }
            ?.trim()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.optLong(key: String): Long? =
        get(key)?.takeIf { !it.isJsonNull }?.let { el ->
            when {
                el.isJsonPrimitive -> runCatching { el.asLong }.getOrNull()
                    ?: runCatching { el.asString.trim().toLongOrNull() }.getOrNull()
                else -> null
            }
        }

    private fun JsonObject.optBoolean(key: String): Boolean? =
        get(key)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }?.let { el ->
            runCatching { el.asBoolean }.getOrNull()
                ?: runCatching { el.asString.trim().toBooleanStrictOrNull() }.getOrNull()
        }

    private fun JsonObject.obj(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.arr(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray
}
