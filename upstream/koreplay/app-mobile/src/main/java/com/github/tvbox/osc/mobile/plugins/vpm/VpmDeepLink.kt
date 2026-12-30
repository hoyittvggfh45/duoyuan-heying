package com.github.tvbox.osc.mobile.plugins.vpm

import java.net.URI
import java.net.URLDecoder

/** 深链安装 VPM 模块的解析结果：[url] 为 .vpm 网络直链，[sha256] 为可选校验值。 */
internal data class VpmInstallLink(val url: String, val sha256: String? = null)

/**
 * 深链安装 VPM 模块：
 * `koreplay://vpm/install?url=<URL 编码的 .vpm 直链>[&sha256=<64 位十六进制>]`
 * 兼容旧 scheme `whalefall://` 与简写 `koreplay://vpm?url=...`、
 * `koreplay://install/vpm?url=...`。只解析不下载，落地后先弹来源确认，
 * 下载完成仍走验签与信任确认，不静默安装。
 */
internal object VpmDeepLink {
    private val schemes = setOf("koreplay", "whalefall", "koreplay-debug")
    private val sha256Pattern = Regex("[0-9a-fA-F]{64}")

    fun parse(raw: String?): VpmInstallLink? {
        val uri = runCatching { URI(raw?.trim().orEmpty()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in schemes) return null
        val host = uri.host?.lowercase() ?: return null
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val matches = (host == "vpm" && (path.isEmpty() || path == "/install")) ||
            (host == "install" && path == "/vpm")
        if (!matches) return null
        val query = parseQuery(uri.rawQuery) ?: return null
        val url = query["url"]?.trim().orEmpty()
        if (url.isEmpty() || url.length > 4096) return null
        val target = runCatching { URI(url) }.getOrNull() ?: return null
        if (target.scheme?.lowercase() !in setOf("http", "https")) return null
        if (target.host.isNullOrBlank() || target.rawUserInfo != null) return null
        val sha256 = query["sha256"]?.trim()?.takeIf { it.isNotEmpty() }
        if (sha256 != null && !sha256Pattern.matches(sha256)) return null
        return VpmInstallLink(url, sha256?.lowercase())
    }

    private fun parseQuery(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrBlank()) return null
        val result = HashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val index = pair.indexOf('=')
            if (index <= 0) continue
            val key = decode(pair.substring(0, index)) ?: return null
            val value = decode(pair.substring(index + 1)) ?: return null
            result.putIfAbsent(key.lowercase(), value)
        }
        return result
    }

    private fun decode(value: String): String? =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()
}
