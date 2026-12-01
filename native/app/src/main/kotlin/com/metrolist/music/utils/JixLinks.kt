package com.metrolist.music.utils

import android.net.Uri
import androidx.core.net.toUri

/**
 * Share links that open JixOne. A YouTube / YouTube Music link becomes a short
 * page on GitHub Pages that hands the item to the app (jixone://), or offers the
 * download and the original YouTube link when JixOne is not installed.
 */
object JixLinks {
    const val SHARE_PAGE = "https://jixa11.github.io/JixOne/s/"
    const val SHARE_HOST = "jixa11.github.io"

    fun share(link: String?): String? {
        val uri = link?.let { runCatching { it.trim().toUri() }.getOrNull() } ?: return link
        val host = uri.host.orEmpty()
        if (!host.endsWith("youtube.com") && host != "youtu.be") return link
        val first = uri.pathSegments.firstOrNull()
        val (key, value) =
            when {
                host == "youtu.be" -> "v" to first
                first == "watch" -> "v" to uri.getQueryParameter("v")
                first == "playlist" -> "list" to uri.getQueryParameter("list")
                first == "browse" -> "b" to uri.pathSegments.getOrNull(1)
                first == "channel" -> "c" to uri.pathSegments.getOrNull(1)
                else -> return link
            }
        if (value.isNullOrBlank() || value == "null") return link
        return "$SHARE_PAGE?$key=${Uri.encode(value)}"
    }

    /** A JixOne link (share page or jixone://) as the YouTube Music link the app already opens. */
    fun toYouTube(uri: Uri): Uri {
        if (uri.scheme != "jixone" && uri.host != SHARE_HOST) return uri
        fun q(key: String) = uri.getQueryParameter(key)?.takeIf(String::isNotBlank)?.let(Uri::encode)
        val target =
            q("v")?.let { "watch?v=$it" }
                ?: q("list")?.let { "playlist?list=$it" }
                ?: q("b")?.let { "browse/$it" }
                ?: q("c")?.let { "channel/$it" }
                ?: return uri
        return "https://music.youtube.com/$target".toUri()
    }
}
