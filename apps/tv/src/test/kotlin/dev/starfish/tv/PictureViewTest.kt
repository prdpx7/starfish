package dev.starfish.tv

import android.view.View.MeasureSpec
import androidx.media3.common.VideoSize
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PictureViewTest {
    private fun measured(video: VideoSize?): List<Pair<Int, Int>> {
        val view = PictureView(ApplicationProvider.getApplicationContext())
        video?.let(view::onVideoSizeChanged)
        view.measure(MeasureSpec.makeMeasureSpec(1920, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY))
        assertEquals(1920 to 1080, view.measuredWidth to view.measuredHeight)
        return (0 until view.childCount).map { view.getChildAt(it).let { c -> c.measuredWidth to c.measuredHeight } }
    }

    @Test fun widePictureIsLetterboxedNotStretchedOrCropped() {
        // Sintel: 2048 × 858. The picture and its subtitles share the fitted frame.
        assertEquals(listOf(1920 to 804, 1920 to 804), measured(VideoSize(2048, 858)))
    }

    @Test fun narrowPictureIsPillarboxedAndAnamorphicPixelsAreRespected() {
        assertEquals(listOf(1440 to 1080, 1440 to 1080), measured(VideoSize(640, 480)))
        // DVD 720 × 480 with 32:27 pixels is 16:9 on screen.
        assertEquals(listOf(1920 to 1080, 1920 to 1080), measured(VideoSize(720, 480, 32f / 27f)))
    }

    @Test fun unknownSizeFillsTheScreenUntilTheFirstFrame() {
        assertEquals(listOf(1920 to 1080, 1920 to 1080), measured(null))
    }
}
