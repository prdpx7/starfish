@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import dev.starfish.platform.createPlayer
import dev.starfish.platform.SubtitleRecovery

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.MediaItem
import dev.starfish.core.Playback
import dev.starfish.core.SubtitleTrack
import dev.starfish.core.UserData
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.io.InterruptedIOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Media3/codec tests against the PC-only fixture server, never the user's media services. */
@RunWith(AndroidJUnit4::class)
class PlaybackIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base = InstrumentationRegistry.getArguments().getString("fixtureOrigin")!! + "/jellyfin"

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    private fun await(message: String, details: () -> String = { "" }, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < until) {
            if (main(condition)) return
            Thread.sleep(50)
        }
        fail(message + main(details))
    }

    private fun playback(subtitle: String = "captions.srt", video: String = "video.mp4", resume: Long = 0) =
        Playback(MediaItem("fixture-movie", "Local codec fixture", userData = UserData(positionTicks = resume * 10_000)),
            "$base/$video", "source", "session", mapOf("X-Emby-Token" to "fixture-viewer"), "Direct play",
            subtitles = listOf(SubtitleTrack(0, "$base/$subtitle", "application/x-subrip", "English", "eng")),
            defaultSubtitleIndex = 0, server = base)

    @Test fun jellyfinStyleSidecarCanBeDisabledAndReenabledAtTheSamePausedPosition() {
        var cues = false
        val errors = mutableListOf<PlaybackException>()
        val player = main {
            playback().createPlayer(instrumentation.targetContext, OkHttpClient()).apply {
                addListener(object : Player.Listener {
                    override fun onCues(cueGroup: CueGroup) { cues = cueGroup.cues.any { it.text?.contains("Starfish fixture caption") == true } }
                    override fun onPlayerError(error: PlaybackException) { errors.add(error) }
                })
                prepare(); play()
            }
        }
        try {
            await("External subtitle never reached the real text renderer") { cues && player.isPlaying }
            // pause() masks application state before the playback thread acknowledges its position.
            // Establish an acknowledged, nonzero paused seek; do not compare a still-moving clock.
            val position = 7_000L
            main { player.pause(); player.seekTo(position) }
            await("Paused seek did not settle") {
                player.playbackState == Player.STATE_READY && !player.isPlaying && player.currentPosition == position
            }
            main {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            }
            await("Off did not clear rendered cues") { !cues }
            main {
                val text = player.currentTracks.groups.first { it.type == C.TRACK_TYPE_TEXT }
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .setOverrideForType(TrackSelectionOverride(text.mediaTrackGroup, listOf(0))).build()
            }
            await("Re-enabling text did not restore cues", details = {
                " position=${player.currentPosition} state=${player.playbackState} cues=${player.currentCues.cues.size}" +
                    " tracks=${player.currentTracks.groups.map { "${it.type}:${it.isSelected}" }}"
            }) { cues }
            main {
                assertEquals(position, player.currentPosition)
                assertFalse(player.playWhenReady)
                assertTrue(errors.isEmpty())
            }
        } finally { main { player.release() } }
    }

    @Test fun hlsVideoAndExternalCaptionsUseTheSameGuardedDataSource() {
        var cues = false
        val errors = mutableListOf<PlaybackException>()
        val player = main {
            playback(video = "master.m3u8").createPlayer(instrumentation.targetContext, OkHttpClient()).apply {
                addListener(object : Player.Listener {
                    override fun onCues(cueGroup: CueGroup) { cues = cueGroup.cues.any { it.text?.contains("Starfish fixture caption") == true } }
                    override fun onPlayerError(error: PlaybackException) { errors.add(error) }
                })
                prepare(); play()
            }
        }
        try {
            await("HLS video/external captions failed to play") { cues && player.isPlaying && player.currentPosition > 500 }
            main { assertTrue(errors.isEmpty()) }
        } finally { main { player.release() } }
    }

    @Test fun forbiddenSubtitleFallsBackOnceWithoutLosingPausedSeekPosition() {
        val p = playback("forbidden.srt", resume = 5_000)
        lateinit var recovery: SubtitleRecovery
        val errors = mutableListOf<PlaybackException>()
        val player = main {
            p.createPlayer(instrumentation.targetContext, OkHttpClient()).apply {
                recovery = SubtitleRecovery(p, this)
                addAnalyticsListener(recovery)
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        if (!recovery.recover(error)) errors.add(error)
                    }
                })
                prepare()
                // Loading the selected sidecar still occurs while paused.
                playWhenReady = false
            }
        }
        try {
            await("403 subtitle did not recover to playable video") { recovery.used && player.playbackState == Player.STATE_READY }
            main {
                assertFalse(player.playWhenReady)
                assertEquals(5_000, player.currentPosition)
                assertTrue(player.currentMediaItem!!.localConfiguration!!.subtitleConfigurations.isEmpty())
                assertTrue(player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
                assertTrue(errors.isEmpty())
                player.play()
            }
            await("Video did not advance after subtitle-only recovery") { player.isPlaying && player.currentPosition > 5_500 }
            main { assertTrue(errors.isEmpty()) }
        } finally { main { player.release() } }
    }

    @Test fun explicitOffDoesNotTurnAnUnusedSubtitleFailureIntoVideoRecovery() {
        val p = playback("forbidden.srt").copy(defaultSubtitleIndex = -1)
        lateinit var recovery: SubtitleRecovery
        val errors = mutableListOf<PlaybackException>()
        val player = main {
            p.createPlayer(instrumentation.targetContext, OkHttpClient()).apply {
                recovery = SubtitleRecovery(p, this)
                addAnalyticsListener(recovery)
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) { errors.add(error) }
                })
                prepare(); play()
            }
        }
        try {
            await("An unused subtitle blocked video with explicit Off") { player.isPlaying && player.currentPosition > 500 }
            main { assertFalse(recovery.used); assertTrue(errors.isEmpty()) }
        } finally { main { player.release() } }
    }

    @Test fun videoReadTimeoutIsReportedWithoutBeingMistakenForASubtitleFailure() {
        val p = playback(video = "slow.mp4")
        lateinit var recovery: SubtitleRecovery
        var error: PlaybackException? = null
        val player = main {
            p.createPlayer(instrumentation.targetContext, OkHttpClient.Builder()
                .readTimeout(150, TimeUnit.MILLISECONDS).build()).apply {
                recovery = SubtitleRecovery(p, this)
                addAnalyticsListener(recovery)
                addListener(object : Player.Listener {
                    override fun onPlayerError(failure: PlaybackException) {
                        if (!recovery.recover(failure)) error = failure
                    }
                })
                prepare(); play()
            }
        }
        try {
            await("Read timeout was not surfaced") { error != null }
            main {
                assertFalse(recovery.used)
                val causes = generateSequence<Throwable>(error!!) { it.cause }.toList()
                assertTrue("Expected an actual timeout, got $causes", causes.any { it is InterruptedIOException })
                assertTrue(error!!.errorCode in setOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
            }
        } finally { main { player.release() } }
    }

    @Test fun forbiddenVideoIsNotMistakenForASubtitleFailure() {
        val p = playback(video = "forbidden.mp4")
        lateinit var recovery: SubtitleRecovery
        var failed = false
        val player = main {
            p.createPlayer(instrumentation.targetContext, OkHttpClient()).apply {
                recovery = SubtitleRecovery(p, this)
                addAnalyticsListener(recovery)
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        failed = !recovery.recover(error)
                    }
                })
                prepare(); play()
            }
        }
        try {
            await("Video failure was not reported") { failed }
            main { assertFalse(recovery.used); assertNotNull(player.playerError) }
        } finally { main { player.release() } }
    }
}
