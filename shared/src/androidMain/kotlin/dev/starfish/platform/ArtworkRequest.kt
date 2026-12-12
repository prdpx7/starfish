package dev.starfish.platform

import dev.starfish.core.jellyfinAuthorization
import android.content.Context
import coil.request.ImageRequest
import dev.starfish.core.ArtworkRole
import dev.starfish.core.MediaItem
import dev.starfish.core.Session
import dev.starfish.core.artwork
import io.ktor.http.URLBuilder

fun artworkRequest(context: Context, item: MediaItem, session: Session, backdrop: Boolean, imageWidth: Int,
    role: ArtworkRole = if (backdrop) ArtworkRole.BACKDROP else ArtworkRole.POSTER): ImageRequest? {
    val source = item.artwork(role) ?: return null
    val width = imageWidth.coerceIn(120, 1920)
    val cacheKey = "${session.server}:${session.userId}:${source.itemId}:${source.type}:${source.tag}:$width"
    val url = URLBuilder("${session.server}/Items/${source.itemId}/Images/${source.type}").apply {
        parameters.append("maxWidth", width.toString())
        parameters.append("quality", "85")
        parameters.append("tag", source.tag)
    }.buildString()
    return ImageRequest.Builder(context).data(url)
        .addHeader("Authorization", jellyfinAuthorization(session.token, session.deviceId))
        .memoryCacheKey(cacheKey).diskCacheKey(cacheKey).build()
}
