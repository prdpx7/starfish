@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import dev.starfish.platform.mediaItem
import dev.starfish.platform.subtitleFailure

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import dev.starfish.core.MediaItem
import dev.starfish.core.Playback
import dev.starfish.core.SubtitleTrack
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackMediaItemTest {
    private val p = Playback(MediaItem("movie", "Fixture movie"), "https://media.invalid/video.mp4", "source", "session",
        mapOf("X-Emby-Token" to "fixture"), "Direct play",
        subtitles = listOf(
            SubtitleTrack(0, "https://media.invalid/subtitle/0.srt", "application/x-subrip", "English", "eng"),
            SubtitleTrack(7, "https://media.invalid/subtitle/7.vtt", "text/vtt", "French SDH", "fra", true, true)),
        defaultSubtitleIndex = 7, server = "https://media.invalid")

    @Test fun serverStreamIndicesBecomeStableTextTracksWithoutChangingVideo() {
        val item = p.mediaItem()
        assertEquals(p.item.id, item.mediaId)
        assertEquals(p.url, item.localConfiguration!!.uri.toString())
        val subtitles = item.localConfiguration!!.subtitleConfigurations
        assertEquals(listOf("jellyfin-subtitle:0", "jellyfin-subtitle:7"), subtitles.map { it.id })
        assertEquals(0, subtitles.first().selectionFlags and C.SELECTION_FLAG_DEFAULT)
        assertTrue(subtitles.last().selectionFlags and C.SELECTION_FLAG_DEFAULT != 0)
        assertTrue(subtitles.last().selectionFlags and C.SELECTION_FLAG_FORCED != 0)
        assertTrue(subtitles.last().roleFlags and C.ROLE_FLAG_CAPTION != 0)
        assertEquals("fra", subtitles.last().language)
    }

    @Test fun explicitOffDoesNotFlagAnySidecarAsDefault() {
        val item = p.copy(defaultSubtitleIndex = -1).mediaItem()
        assertTrue(item.localConfiguration!!.subtitleConfigurations.all { it.selectionFlags and C.SELECTION_FLAG_DEFAULT == 0 })
    }

    @Test fun subtitleOnlyFallbackRetainsVideoAndRemovesFailedSidecars() {
        val item = p.mediaItem(withSubtitles = false)
        assertEquals(p.url, item.localConfiguration!!.uri.toString())
        assertEquals(p.item.id, item.mediaId)
        assertTrue(item.localConfiguration!!.subtitleConfigurations.isEmpty())
    }

    @Test fun subtitleHttpFailureIsNotConfusedWithAVideoOrUnrelatedFailure() {
        fun failure(url: String): PlaybackException {
            val cause = HttpDataSource.HttpDataSourceException(DataSpec(Uri.parse(url)),
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
            return PlaybackException("fixture", cause, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        }
        assertTrue(p.subtitleFailure(failure(p.subtitles.first().url)))
        assertFalse(p.subtitleFailure(failure(p.url)))
        assertFalse(p.subtitleFailure(failure("https://media.invalid/another.srt")))
    }
}
