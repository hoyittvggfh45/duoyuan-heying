package com.github.tvbox.osc.mobile.security

import java.net.URI

/** Restrict browser callbacks to our exact HTTPS endpoint before extension dispatch. */
internal object OAuthCallbackLinks {
    private const val HOST = "hjdhnx.github.io"
    private const val PATH = "/WhaleFall/trakt/callback/"

    fun route(raw: String, appScheme: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        // 鲸落影视旧 scheme whalefall 与原版 koreplay 都接收。
        if (uri.scheme.equals(appScheme, ignoreCase = true) ||
            uri.scheme.equals("whalefall", ignoreCase = true)
        ) return raw
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(HOST, ignoreCase = true) ||
            uri.rawUserInfo != null ||
            uri.port !in listOf(-1, 443) ||
            uri.rawPath != PATH
        ) return null

        // Keep code/state encoding intact; TraktAuth still validates the saved PKCE state.
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "$appScheme://trakt/callback$query"
    }
}
