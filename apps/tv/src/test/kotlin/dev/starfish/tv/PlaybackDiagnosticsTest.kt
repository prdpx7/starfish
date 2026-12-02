@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package dev.starfish.tv

import android.net.Uri
import android.util.SparseArray
import androidx.media3.common.*
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import dev.starfish.platform.PlaybackDiagnostics
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaybackDiagnosticsTest {
    private var now = 100L
    private val stats = PlaybackDiagnostics { now }
    private val event = AnalyticsListener.EventTime(0, Timeline.EMPTY, 0, null, 0, Timeline.EMPTY, 0, null, 0, 0)
    private val events = AnalyticsListener.Events(FlagSet.Builder().build(), SparseArray())
    private val position = Player.PositionInfo(null, 0, null, 0, 0, 0, -1, -1)
    private fun state(value: Int, play: Boolean = true, suppressed: Boolean = false) {
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getPlaybackState" -> value
                "getPlayWhenReady" -> play
                "getPlaybackSuppressionReason" -> if (suppressed) 1 else 0
                "getTotalBufferedDuration" -> 2_000L
                else -> error("Unexpected player call: ${method.name}")
            }
        } as Player
        stats.onEvents(player, events)
    }
    private fun frame() { stats.onRenderedFirstFrame(event, Any(), now) }
    private fun seek() { stats.onPositionDiscontinuity(event, position, position, Player.DISCONTINUITY_REASON_SEEK) }

    @Test fun initialLoadPauseSuppressionAndSeekAreNotRebufferEvents() {
        stats.preparing(); state(Player.STATE_BUFFERING)
        now = 400; frame(); state(Player.STATE_BUFFERING)
        assertEquals("A renderer can produce its first frame before initial READY", 0, stats.snapshot().rebufferCount)
        state(Player.STATE_READY)
        assertEquals(300L, stats.snapshot().firstFrameMs)
        now = 500; seek(); state(Player.STATE_BUFFERING)
        now = 650; frame(); state(Player.STATE_READY)
        assertEquals(150L, stats.snapshot().lastSeekFrameMs)
        state(Player.STATE_BUFFERING, play = false)
        state(Player.STATE_BUFFERING, suppressed = true)
        assertEquals(0, stats.snapshot().rebufferCount)
        assertEquals(1, stats.snapshot().observedSeekFrames)
    }
    @Test fun repeatedBufferEventsCoalesceAndCloseFreezesElapsedTime() {
        stats.preparing(); frame(); state(Player.STATE_READY)
        now = 200; state(Player.STATE_BUFFERING)
        repeat(10_000) { state(Player.STATE_BUFFERING) }
        now = 550
        assertEquals(350L, stats.snapshot().rebufferMs)
        stats.close(); stats.close()
        now = 100_000; state(Player.STATE_BUFFERING)
        assertEquals(350L, stats.snapshot().rebufferMs)
        assertEquals(1, stats.snapshot().rebufferCount)
    }
    @Test fun missingSeekFrameIsUnknownAndDoesNotHideLaterRebuffering() {
        stats.preparing(); frame(); state(Player.STATE_READY)
        seek(); state(Player.STATE_BUFFERING); state(Player.STATE_READY)
        assertNull(stats.snapshot().lastSeekFrameMs)
        now = 300; state(Player.STATE_BUFFERING)
        now = 500; frame(); state(Player.STATE_READY)
        assertEquals(1, stats.snapshot().rebufferCount)
        assertEquals(200L, stats.snapshot().rebufferMs)
        assertNull(stats.snapshot().lastSeekFrameMs)
    }
    @Test fun rendererCountersSurviveDisableWithoutDoubleCountingOrConfusingSkippedAndDropped() {
        val first = DecoderCounters().apply { renderedOutputBufferCount = 90; droppedBufferCount = 2; skippedOutputBufferCount = 7 }
        stats.onVideoEnabled(event, first)
        assertEquals(90L, stats.snapshot().renderedFrames)
        stats.onVideoDisabled(event, first); stats.onVideoDisabled(event, first)
        val second = DecoderCounters().apply { renderedOutputBufferCount = 10; skippedOutputBufferCount = 1 }
        stats.onVideoEnabled(event, second)
        val snapshot = stats.snapshot()
        assertEquals(100L, snapshot.renderedFrames)
        assertEquals(2L, snapshot.droppedFrames)
        assertEquals(8L, snapshot.skippedFrames)
        stats.close()
        second.renderedOutputBufferCount = 999
        stats.onVideoEnabled(event, DecoderCounters())
        assertEquals(snapshot, stats.snapshot())
    }
    @Test fun diagnosticsDoNotKeepNetworkHeadersUrlsOrArbitraryFormatLabels() {
        val uri = Uri.parse("https://fixture.invalid/movie?api_key=secret-fixture")
        val load = LoadEventInfo(1, DataSpec(uri), uri, mapOf("Authorization" to listOf("secret-fixture")), 0, 30, 1024)
        stats.onLoadCompleted(event, load, MediaLoadData(C.DATA_TYPE_MEDIA))
        stats.onLoadCompleted(event, load, MediaLoadData(C.DATA_TYPE_MANIFEST))
        stats.onVideoInputFormatChanged(event, Format.Builder().setSampleMimeType("video/hevc")
            .setWidth(3840).setHeight(2160).setFrameRate(24f).setLabel("secret-fixture").setId(uri.toString()).build(), null)
        stats.onVideoDecoderInitialized(event, "c2.fixture.hevc.decoder", 0, 12)
        val snapshot = stats.snapshot()
        assertEquals(1024L, snapshot.completedLoadBytes)
        assertTrue(snapshot.displayText().contains("3840×2160"))
        assertFalse(snapshot.displayText().contains("secret-fixture"))
        assertFalse(snapshot.displayText().contains("https://"))
    }
    @Test fun everyPlaybackLifetimeStartsEmpty() {
        stats.preparing(); frame()
        val fresh = PlaybackDiagnostics { now }.snapshot()
        assertNull(fresh.firstFrameMs)
        assertNull(fresh.videoDecoder)
        assertEquals(0L, fresh.renderedFrames)
    }
}
