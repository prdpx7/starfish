@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.finesse.tv

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import dev.finesse.core.Playback

internal fun Playback.mediaItem(withSubtitles: Boolean = true): MediaItem = MediaItem.Builder()
    .setUri(url)
    .setMediaId(item.id)
    .setMediaMetadata(MediaMetadata.Builder().setTitle(item.name).setDisplayTitle(item.title).build())
    .setSubtitleConfigurations(if (!withSubtitles) emptyList() else subtitles.map { track ->
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
            .setId("jellyfin-subtitle:${track.index}")
            .setMimeType(track.mimeType)
            .setLanguage(track.language)
            .setLabel(track.label)
            .setSelectionFlags((if (track.index == defaultSubtitleIndex) C.SELECTION_FLAG_DEFAULT else 0) or
                (if (track.forced) C.SELECTION_FLAG_FORCED else 0))
            .setRoleFlags(if (track.hearingImpaired) C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND else C.ROLE_FLAG_SUBTITLE)
            .build()
    })
    .build()

internal fun Playback.subtitleFailure(error: PlaybackException): Boolean {
    if (error is ExoPlaybackException && error.rendererFormat?.sampleMimeType?.let(MimeTypes::isText) == true)
        return true
    var cause: Throwable? = error
    while (cause != null) {
        val failedUrl = (cause as? HttpDataSource.HttpDataSourceException)?.dataSpec?.uri?.toString()
        if (failedUrl != null && subtitles.any { it.url == failedUrl }) return true
        cause = cause.cause
    }
    return false
}
