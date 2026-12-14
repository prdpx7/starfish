@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import android.content.Context
import android.view.Gravity
import android.os.Build
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.SubtitleView
import kotlin.math.roundToInt

/**
 * The film and its subtitles, and nothing else. Media3's PlayerView also builds a full controls UI (and pulls in a
 * list library for its menus) that this app hides; here there is one SurfaceView, the cheapest path to the
 * screen, sized to the picture's shape, with the subtitles drawn over the picture itself.
 */
internal class PictureView(context: Context) : FrameLayout(context), Player.Listener, SurfaceHolder.Callback {
    private val surface = SurfaceView(context)
    val subtitles = SubtitleView(context)
    /** Width over height of the picture as shown; 0 until the first frame's size is known. */
    private var shape = 0f
    /** The rate asked of the display; 0 when unknown. */
    private var frameRate = 0f
    /** The server's measurement, for containers that declare no rate (MKV); 0 when unknown. */
    var declaredFrameRate = 0f
        set(value) { if (field != value) { field = value; matchFrameRate() } }

    var player: Player? = null
        set(value) {
            if (field === value) return
            field?.let { it.removeListener(this); it.clearVideoSurfaceView(surface) }
            field = value
            subtitles.setCues(value?.currentCues?.cues.orEmpty())
            // This view asks the display for the film's rate itself (see matchFrameRate).
            (value as? ExoPlayer)?.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF)
            value?.let { it.setVideoSurfaceView(surface); it.addListener(this); onVideoSizeChanged(it.videoSize) }
            matchFrameRate()
        }

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(surface, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        addView(subtitles, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        surface.holder.addCallback(this)
    }

    override fun onTracksChanged(tracks: Tracks) = matchFrameRate()

    /**
     * A 24 fps film on a 60 Hz output repeats frames unevenly (3:2 judder). Media3 only asks for the film's rate
     * when the switch is seamless, which on most TVs it is not; asking with CHANGE_FRAME_RATE_ALWAYS lets the TV
     * switch whenever its "Match content frame rate" setting allows. The setting stays the user's: "Never" still
     * means never.
     */
    private fun matchFrameRate() {
        val player = player
        // The selected video track's rate, known from the container before the decoder reports a format.
        val chosen = player?.currentTracks?.groups?.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
        val next = if (player == null) 0f
            else listOfNotNull(chosen?.frameRate, (player as? ExoPlayer)?.videoFormat?.frameRate, declaredFrameRate)
                .firstOrNull { it > 0f } ?: 0f
        if (next == frameRate) return
        frameRate = next
        applyFrameRate()
    }

    private fun applyFrameRate() {
        val target = surface.holder.surface?.takeIf { it.isValid } ?: return
        runCatching {
            when {
                Build.VERSION.SDK_INT >= 31 -> target.setFrameRate(frameRate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS)
                Build.VERSION.SDK_INT >= 30 -> target.setFrameRate(frameRate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = applyFrameRate()
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = Unit

    override fun onVideoSizeChanged(videoSize: VideoSize) {
        val next = if (videoSize.width == 0 || videoSize.height == 0) 0f
            else videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
        if (next != shape) { shape = next; requestLayout() }
        matchFrameRate()
    }

    override fun onCues(cueGroup: CueGroup) = subtitles.setCues(cueGroup.cues)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        // Fit the picture inside the screen, centred, never stretched or cropped.
        var pictureWidth = width
        var pictureHeight = height
        if (shape > 0f && width > 0 && height > 0) {
            if (width / shape <= height) pictureHeight = (width / shape).roundToInt()
            else pictureWidth = (height * shape).roundToInt()
        }
        val w = MeasureSpec.makeMeasureSpec(pictureWidth, MeasureSpec.EXACTLY)
        val h = MeasureSpec.makeMeasureSpec(pictureHeight, MeasureSpec.EXACTLY)
        for (index in 0 until childCount) getChildAt(index).measure(w, h)
        setMeasuredDimension(width, height)
    }
}
