package dev.starfish.core

import io.ktor.http.*

/** Negotiated media stays inside the configured Jellyfin base; tokens travel only in headers. */
fun jellyfinStreamUrl(server: String, path: String): String {
    val base = Url(server)
    val basePath = base.encodedPath.trimEnd('/')
    val address = when {
        path.startsWith("//") -> "${base.protocol.name}:$path"
        path.startsWith('/') && basePath.isNotEmpty() && path.startsWith("$basePath/") ->
            server.removeSuffix(basePath) + path
        path.startsWith('/') -> server.trimEnd('/') + path
        Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(path) -> path
        else -> server.trimEnd('/') + "/" + path
    }
    val url = Url(address)
    require(url.protocol == base.protocol && url.host == base.host && url.port == base.port &&
        url.user.isNullOrEmpty() && url.password.isNullOrEmpty() &&
        (basePath.isEmpty() || url.encodedPath.startsWith("$basePath/")) &&
        safeMediaPath(url.encodedPath)) {
        "The server returned media outside the configured Jellyfin address."
    }
    return URLBuilder(url).apply {
        parameters.names().filter { name ->
            name.lowercase().replace("_", "").replace("-", "") in
                setOf("apikey", "accesstoken", "token", "xembytoken", "authorization")
        }.forEach(parameters::remove)
        fragment = ""
    }.buildString()
}

private fun safeMediaPath(path: String): Boolean = path.split('/').all { encoded ->
    var segment = encoded
    // Reject separators/dot traversal before either OkHttp or a reverse proxy can normalize them.
    repeat(4) {
        val decoded = segment.decodeURLPart()
        if (decoded in setOf(".", "..") || decoded.any { it == '/' || it == '\\' }) return@all false
        if (decoded == segment) return@all true
        segment = decoded
    }
    false
}

internal fun MediaStream.subtitle(server: String): SubtitleTrack? {
    if (type != "Subtitle" || index < 0 || deliveryMethod != "External") return null
    val address = deliveryUrl?.takeIf { it.isNotBlank() } ?: return null
    val url = runCatching { jellyfinStreamUrl(server, address) }.getOrNull() ?: return null
    // Delivery can convert the original codec, so use the negotiated output format, not Codec.
    val mime = when (Url(url).encodedPath.substringAfterLast('.').lowercase()) {
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "ass", "ssa" -> "text/x-ssa"
        else -> return null
    }
    return SubtitleTrack(index, url, mime, displayTitle.ifBlank { language ?: "Subtitle track ${index + 1}" },
        language, forced, hearingImpaired)
}
