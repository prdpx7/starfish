package dev.finesse.platform

import android.content.Context
import coil.request.ImageRequest
import dev.finesse.core.MediaItem
import dev.finesse.core.Session

/** Jellyfin episodes often inherit art instead of carrying their own image tags. */
fun artworkRequest(context: Context, item: MediaItem, session: Session, backdrop: Boolean, imageWidth: Int): ImageRequest? {
    val ownBackdrop = backdrop && item.backdropTags.isNotEmpty()
    val parentBackdrop = backdrop && !ownBackdrop && item.parentBackdropId != null && item.parentBackdropTags.isNotEmpty()
    val seriesPoster = !ownBackdrop && !parentBackdrop && item.type == "Episode" && item.seriesId != null && item.seriesImageTag != null
    val id = when {
        parentBackdrop -> item.parentBackdropId
        seriesPoster -> item.seriesId
        else -> item.id
    }
    val type = if (ownBackdrop || parentBackdrop) "Backdrop/0" else "Primary"
    val tag = when {
        ownBackdrop -> item.backdropTags.first()
        parentBackdrop -> item.parentBackdropTags.first()
        seriesPoster -> item.seriesImageTag
        else -> item.imageTags["Primary"]
    } ?: return null
    val cacheKey = "${session.server}:${session.userId}:$id:$type:$tag:$imageWidth"
    return ImageRequest.Builder(context)
        .data("${session.server}/Items/$id/Images/$type?maxWidth=$imageWidth&quality=85&tag=$tag")
        .addHeader("X-Emby-Token", session.token)
        .memoryCacheKey(cacheKey).diskCacheKey(cacheKey).build()
}
