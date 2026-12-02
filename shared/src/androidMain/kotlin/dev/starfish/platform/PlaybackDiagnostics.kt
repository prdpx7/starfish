@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.platform

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.util.Locale

/** One playback lifetime, application-thread callbacks. No frame history, URLs, headers or disk writes. */
class PlaybackDiagnostics(private val clock: () -> Long = SystemClock::elapsedRealtime) : AnalyticsListener {
    private var preparedAt: Long? = null
    private var firstFrameMs: Long? = null
    private var seekAt: Long? = null
    private var seekBuffering = false
    private var lastSeekFrameMs: Long? = null
    private var observedSeekFrames = 0
    private var seekCount = 0
    private var hasPlayedReady = false
    private var rebufferAt: Long? = null
    private var rebufferMs = 0L
    private var rebufferCount = 0
    private var bytesLoaded = 0L
    private var audioUnderruns = 0
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private var videoFormat: String? = null
    private var activeCounters: DecoderCounters? = null
    private var completedRendered = 0L
    private var completedDropped = 0L
    private var completedSkipped = 0L
    private var bufferedMs = 0L
    private var closedAt: Long? = null

    fun preparing() { if (preparedAt == null) preparedAt = clock() }

    override fun onVideoEnabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        if (closedAt == null) activeCounters = decoderCounters
    }
    override fun onVideoDisabled(eventTime: AnalyticsListener.EventTime, decoderCounters: DecoderCounters) {
        if (closedAt != null || activeCounters !== decoderCounters) return
        decoderCounters.ensureUpdated()
        completedRendered += decoderCounters.renderedOutputBufferCount
        completedDropped += decoderCounters.droppedBufferCount
        completedSkipped += decoderCounters.skippedOutputBufferCount
        activeCounters = null
    }
    override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
        initializedTimestampMs: Long, initializationDurationMs: Long) { if (closedAt == null) videoDecoder = codecName(decoderName) }
    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
        initializedTimestampMs: Long, initializationDurationMs: Long) { if (closedAt == null) audioDecoder = codecName(decoderName) }
    override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?) {
        if (closedAt != null) return
        // Deliberately exclude format label, id, DRM data and arbitrary metadata.
        videoFormat = listOfNotNull(format.sampleMimeType?.let(::codecName),
            if (format.width > 0 && format.height > 0) "${format.width}×${format.height}" else null,
            format.frameRate.takeIf { it > 0 && it.isFinite() }?.let { String.format(Locale.ROOT, "%.2f fps", it) },
            format.bitrate.takeIf { it > 0 }?.let { String.format(Locale.ROOT, "%.1f Mbps", it / 1_000_000.0) })
            .joinToString(" · ")
    }
    override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
        if (closedAt != null) return
        val now = clock()
        if (firstFrameMs == null) firstFrameMs = preparedAt?.let { (now - it).coerceAtLeast(0) }
        seekAt?.let { lastSeekFrameMs = (now - it).coerceAtLeast(0); observedSeekFrames++ }
        seekAt = null
    }
    override fun onPositionDiscontinuity(eventTime: AnalyticsListener.EventTime, oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo, reason: Int) {
        if (closedAt != null || reason != Player.DISCONTINUITY_REASON_SEEK) return
        finishRebuffer(clock())
        seekCount++
        seekBuffering = true
        seekAt = clock()
        lastSeekFrameMs = null
    }
    override fun onEvents(player: Player, events: AnalyticsListener.Events) {
        if (closedAt != null) return
        observeState(player.playbackState, player.playWhenReady, player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE,
            player.totalBufferedDuration)
    }
    internal fun observeState(state: Int, wantsPlayback: Boolean, suppressed: Boolean, buffered: Long) {
        val now = clock()
        bufferedMs = buffered.coerceAtLeast(0)
        if (state == Player.STATE_READY) {
            seekBuffering = false
            if (wantsPlayback && !suppressed && firstFrameMs != null) hasPlayedReady = true
        }
        if (state == Player.STATE_BUFFERING && !seekBuffering) seekAt = null
        val starving = state == Player.STATE_BUFFERING && wantsPlayback && !suppressed && hasPlayedReady && !seekBuffering
        if (starving && rebufferAt == null) { rebufferAt = now; rebufferCount++ }
        if (!starving) finishRebuffer(now)
        // If first-frame callbacks are absent after a seek, do not manufacture seek latency.
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) seekAt = null
    }
    override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
        if (closedAt != null) return
        if (mediaLoadData.dataType == C.DATA_TYPE_MEDIA || mediaLoadData.dataType == C.DATA_TYPE_MEDIA_INITIALIZATION)
            bytesLoaded += loadEventInfo.bytesLoaded.coerceAtLeast(0)
    }
    override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long) { if (closedAt == null) audioUnderruns++ }

    private fun finishRebuffer(now: Long) {
        rebufferAt?.let { rebufferMs += (now - it).coerceAtLeast(0) }
        rebufferAt = null
    }
    fun close() {
        if (closedAt != null) return
        closedAt = clock()
        finishRebuffer(closedAt!!)
        seekAt = null
        activeCounters?.let {
            it.ensureUpdated()
            completedRendered += it.renderedOutputBufferCount
            completedDropped += it.droppedBufferCount
            completedSkipped += it.skippedOutputBufferCount
        }
        activeCounters = null
    }
    fun snapshot(): PlaybackDiagnosticSnapshot {
        val now = closedAt ?: clock()
        activeCounters?.ensureUpdated()
        return PlaybackDiagnosticSnapshot(videoDecoder, audioDecoder, videoFormat, firstFrameMs,
            completedRendered + (activeCounters?.renderedOutputBufferCount ?: 0),
            completedDropped + (activeCounters?.droppedBufferCount ?: 0),
            completedSkipped + (activeCounters?.skippedOutputBufferCount ?: 0),
            rebufferCount, rebufferMs + (rebufferAt?.let { now - it } ?: 0).coerceAtLeast(0),
            seekCount, observedSeekFrames, lastSeekFrameMs, bytesLoaded, bufferedMs, audioUnderruns)
    }
    private fun codecName(value: String) = value.take(120).filter { it.isLetterOrDigit() || it in "._-/" }
}

@kotlinx.serialization.Serializable
data class PlaybackDiagnosticSnapshot(
    val videoDecoder: String?, val audioDecoder: String?, val videoFormat: String?, val firstFrameMs: Long?,
    val renderedFrames: Long, val droppedFrames: Long, val skippedFrames: Long,
    val rebufferCount: Int, val rebufferMs: Long, val seeks: Int, val observedSeekFrames: Int,
    val lastSeekFrameMs: Long?, val completedLoadBytes: Long, val bufferedMs: Long, val audioUnderruns: Int,
) {
    fun displayText(): String = listOf(
        "Snapshot · this playback only",
        "Video: ${videoFormat ?: "Not observed"}",
        "Video decoder: ${videoDecoder ?: "Not observed"}",
        "Audio decoder: ${audioDecoder ?: "Not observed"}",
        "First frame after prepare: ${firstFrameMs?.let { "$it ms" } ?: "Not observed"}",
        "Video buffers: $renderedFrames rendered · $droppedFrames dropped · $skippedFrames skipped",
        "Rebuffering: $rebufferCount events · $rebufferMs ms",
        "Seek first-frame: ${lastSeekFrameMs?.let { "$it ms" } ?: "Not observed"} · $observedSeekFrames/$seeks observed",
        "Buffered: $bufferedMs ms · completed media loads: $completedLoadBytes bytes",
        "Audio underruns: $audioUnderruns",
        "Rebuffering excludes initial load, seeks and pause. Skips are not drops; bytes exclude in-flight loads. Not hardware/HDR certification."
    ).joinToString("\n")
}
