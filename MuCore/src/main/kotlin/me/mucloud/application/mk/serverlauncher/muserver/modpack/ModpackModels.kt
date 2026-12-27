package me.mucloud.application.mk.serverlauncher.muserver.modpack

/**
 * 整合包来源格式。
 *
 * - [MODRINTH]：Modrinth `.mrpack`（根目录 `modrinth.index.json`）
 * - [MCBBS]：MCBBS 整合包（根目录 `mcbbs.packmeta`）
 * - [CURSEFORGE]：CurseForge 整合包（根目录 `manifest.json`）
 */
enum class ModpackFormat { MODRINTH, MCBBS, CURSEFORGE }

/** 整合包声明的加载器种类。Quilt 本版只识别不安装。 */
enum class ModpackLoaderKind { FORGE, NEOFORGE, FABRIC, QUILT, VANILLA }

/**
 * 整合包声明的加载器。
 *
 * @param kind 加载器种类
 * @param version 加载器版本号（Forge `47.2.0`、NeoForge `21.1.80`、Fabric loader `0.16.5`）；
 *                vanilla 时为 null
 */
data class LoaderSpec(
    val kind: ModpackLoaderKind,
    val version: String? = null,
)

/** 单文件可校验的哈希值（缺失即 null）。 */
data class ModpackFileHashes(
    val sha1: String? = null,
    val sha512: String? = null,
)

/**
 * 文件来源。
 *
 * - [DIRECT]：整合包清单里直接给了下载 URL（mrpack 的 `downloads` 列表）
 * - [CURSE]：只有 CurseForge 的 projectID/fileID，要阶段 2 走 CF 链换下载地址
 * - [IN_ARCHIVE]：文件就躺在整合包 zip 里，按 [ModpackFileEntry.archivePath] 取
 */
enum class ModpackFileSource { DIRECT, CURSE, IN_ARCHIVE }

/**
 * 一个待落到服务端目录的文件。
 *
 * 字段按来源区分使用：
 * - `target` 是相对服务器根目录的目标路径（正斜杠）。
 * - `url` / `urls` 用于 [DIRECT]：`url` 取列表第一个作为主下载地址，`urls` 保留全部候选。
 * - `projectId` / `fileId` 用于 [CURSE]。
 * - `archivePath` 用于 [IN_ARCHIVE]：zip 内的完整条目名。
 *
 * [CURSE] 条目的 `target` 在解析阶段只能定到目录（`mods/`），因为 CurseForge 的文件名
 * 要等阶段 2 拿到下载响应才有；阶段 2 补全规则为 `target + fileName`。
 */
data class ModpackFileEntry(
    val source: ModpackFileSource,
    val target: String,
    val url: String? = null,
    val urls: List<String> = emptyList(),
    val hashes: ModpackFileHashes = ModpackFileHashes(),
    val size: Long? = null,
    val projectId: Long? = null,
    val fileId: Long? = null,
    val archivePath: String? = null,
    val required: Boolean = true,
)

/**
 * 三格式统一后的整合包描述。
 *
 * @param format 来源格式
 * @param name 整合包名
 * @param version 整合包版本（CF 的 `version` / mrpack 的 `versionId` / MCBBS 的 `version`）
 * @param author 作者，拿不到为 null
 * @param description 简介，拿不到为 null
 * @param minecraft Minecraft 版本，如 `1.20.1`
 * @param loader 加载器
 * @param typeId 直接对应 MKSL 的 [me.mucloud.application.mk.serverlauncher.muserver.MCJEServerType.id]
 * @param vercode 直接能喂给 [me.mucloud.application.mk.serverlauncher.muserver.MCJEServerType.getCoreFile] 的版本号
 * @param files 待下载文件清单（不含 overrides 层里的文件）
 * @param overridesLayers 覆盖层目录，**按解压顺序排列**：后者覆盖前者。
 *        普通整合包为 `["overrides"]`；mrpack 为 `["overrides", "server-overrides"]`，
 *        即服务端专属覆盖优先于通用覆盖。
 * @param curseFileCount 需要走 CurseForge 链的条目数（阶段 2 的进度/前置判断用）
 * @param warnings 解析期产生的非致命告警（缺字段、忽略的附加组件、兜底合并等）
 */
data class ModpackSpec(
    val format: ModpackFormat,
    val name: String,
    val version: String?,
    val author: String? = null,
    val description: String? = null,
    val minecraft: String,
    val loader: LoaderSpec,
    val typeId: String,
    val vercode: String,
    val files: List<ModpackFileEntry>,
    val overridesLayers: List<String>,
    val curseFileCount: Int,
    val warnings: List<String>,
)
