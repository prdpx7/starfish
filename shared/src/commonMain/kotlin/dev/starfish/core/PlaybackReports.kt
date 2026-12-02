package dev.starfish.core

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

data class PlaybackReport(
    val session: Session,
    val playback: Playback,
    val positionMs: Long,
    val paused: Boolean,
    val event: String,
)

/** In-memory only. One sender, one latest progress per session, no automatic POST retries. */
class PlaybackReports(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val send: suspend (PlaybackReport) -> Unit,
) {
    private class Pending(val start: PlaybackReport) {
        var started = false
        var latest = start
        var progress: PlaybackReport? = null
        var stop: PlaybackReport? = null
    }

    private val lock = SynchronizedObject()
    private val pending = ArrayDeque<Pending>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var latestPlayback: Playback? = null
    private var closed = false
    private val worker = scope.launch(dispatcher) {
        for (ignored in wake) {
            while (true) {
                val report = synchronized(lock) { next() } ?: break
                ensureActive()
                try {
                    send(report)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed/uncertain acknowledgement is not permission to replay a session POST.
                }
            }
        }
    }

    fun offer(session: Session, playback: Playback, positionMs: Long, paused: Boolean, event: String) {
        require(event in setOf("Playing", "Playing/Progress", "Playing/Stopped"))
        val report = PlaybackReport(session, playback, positionMs.coerceAtLeast(0), paused, event)
        synchronized(lock) {
            if (closed) return
            if (event == "Playing") {
                if (latestPlayback === playback || pending.any { it.start.playback === playback }) return
                // Replacing a player must not leave its reported session open if disposal missed Stop.
                pending.lastOrNull()?.let { previous ->
                    if (previous.stop == null) {
                        previous.stop = previous.latest.copy(paused = true, event = "Playing/Stopped")
                        previous.progress = null
                    }
                }
                if (pending.size == MAX_SESSIONS) {
                    // Preserve every already-dispatched Start's Stop. Skip an entirely unsent
                    // intermediate session instead of retaining an unbounded rapid-title backlog.
                    pending.removeAt(pending.indexOfFirst { !it.started })
                }
                pending.addLast(Pending(report))
                latestPlayback = playback
            } else {
                val current = pending.find { it.start.playback === playback } ?: return
                if (current.stop != null) return
                current.latest = report
                if (event == "Playing/Stopped") {
                    current.progress = null
                    current.stop = report
                } else {
                    // Pause/resume and heartbeats share this slot. Arrival order, not max position,
                    // wins so an intentional rewind is never replaced by older forward progress.
                    current.progress = report
                }
            }
            wake.trySend(Unit)
        }
    }

    // Called only under lock. Start/Stop retain order; Stop supersedes unsent progress.
    private fun next(): PlaybackReport? {
        val first = pending.firstOrNull() ?: return null
        if (!first.started) {
            first.started = true
            return first.start
        }
        first.stop?.let {
            pending.removeFirst()
            return it
        }
        return first.progress.also { first.progress = null }
    }

    fun close() {
        synchronized(lock) {
            closed = true
            pending.clear()
            latestPlayback = null
        }
        worker.cancel()
        wake.close()
    }

    private companion object {
        const val MAX_SESSIONS = 4
    }
}
