package dev.starfish.tv

import dev.starfish.core.MediaItem
import dev.starfish.core.MediaStream
import dev.starfish.core.UserData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TitleLabelsTest {
    private fun video(width: Int?, height: Int?, range: String? = null) =
        MediaItem("id", "Fixture", streams = listOf(MediaStream(type = "Video", width = width, height = height, videoRangeType = range)))

    @Test fun aScopeFourKFilmIsNotMistakenForHdByItsShortHeight() {
        assertEquals("4K · Dolby Vision", pictureLabel(video(3840, 1606, "DOVIWithHDR10")))
        assertEquals("HD 1080p", pictureLabel(video(1920, 800, "SDR")))
        assertEquals("HD 720p · HDR10", pictureLabel(video(null, 720, "HDR10")))
    }

    @Test fun pictureIsUnknownUntilJellyfinListsAVideoStream() {
        assertNull(pictureLabel(MediaItem("id", "Fixture")))
    }

    @Test fun resumeTimeCountsWhatIsLeftNotTheRuntime() {
        val minute = 600_000_000L
        val item = MediaItem("id", "Fixture", runtimeTicks = 165 * minute, userData = UserData(positionTicks = 99 * minute))
        assertEquals("1h 6m left", item.timeLeft())
        assertEquals("2h 45m", item.runtimeLabel())
        assertNull(MediaItem("id", "Fixture").timeLeft())
    }
}
