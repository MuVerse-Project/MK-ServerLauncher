package me.mucloud.application.mk.serverlauncher.muserver.modpack

import java.io.File

/**
 * 路径安全工具：处理来自整合包元数据的不可信路径。
 *
 * 三个入口共用：
 * - 规范化来自 `files[].path` 的相对目标路径；
 * - 校验 zip 内条目名；
 * - 把相对目标路径落成 [File] 时断言它仍在根目录内。
 */
object ZipSafe {

    /** 路径里不允许出现的字符：NUL（截断攻击） */
    private const val NUL = '\u0000'

    /**
     * 把一段不可信路径整理成可用的相对路径（正斜杠），不合法返回 null。
     *
     * 拒绝：空、含 NUL、绝对路径、带盘符（`C:`）、以 `/` 或 `\` 开头、任意 `..` 路径段。
     * 允许并归一化：重复斜杠、`./` 段、前后空白。
     */
    fun normalizeRelativePath(raw: String?): String? {
        if (raw == null) return null
        val s = raw.trim().replace('\\', '/')
        if (s.isEmpty() || s.contains(NUL)) return null
        if (s.startsWith("/")) return null
        if (s.length >= 2 && s[1] == ':') return null
        if (s.contains("://")) return null

        val parts = s.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) return null
        if (parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    /** 同 [normalizeRelativePath] 的判定式写法，便于在断言处直接当谓词用。 */
    fun isSafeRelativePath(path: String): Boolean = normalizeRelativePath(path) != null

    /**
     * 把相对路径解析到 `rootDir` 之下，用 `canonicalFile` 做二次确认（防符号链接 / 盘符跳转）。
     *
     * @throws SecurityException 路径不合规，或规范化后落到 rootDir 之外
     */
    fun resolveInside(rootDir: File, relativePath: String): File {
        val rel = normalizeRelativePath(relativePath)
            ?: throw SecurityException("不安全的相对路径：$relativePath")
        val base = rootDir.canonicalFile
        val target = File(base, rel).canonicalFile
        val basePath = base.path
        val targetPath = target.path
        val inside = targetPath == basePath || targetPath.startsWith(basePath + File.separator)
        if (!inside) throw SecurityException("路径越出根目录：$relativePath -> $targetPath")
        return target
    }
}
