package dev.finesse.tv

import dev.finesse.core.MediaItem
import dev.finesse.core.Playback
import dev.finesse.core.Session
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackReportsTest {
    private val session = Session("http://fixture.invalid", "fixture-token", "viewer", "Fixture", "device")
    private fun playback(id: String = "movie") = Playback(
        MediaItem(id, "Fixture $id"), "${session.server}/Videos/$id/stream", "source-$id",
        "play-$id", emptyMap(), "Direct play", server = session.server,
    )

    @Test fun tenThousandPauseResumeEventsKeepOnlyTheLatestIncludingAnIntentionalRewind() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val gate = CompletableDeferred<Unit>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) {
            sent += it
            if (it.event == "Playing") gate.await()
        }
        val p = playback()
        reports.offer(session, p, 0, false, "Playing")
        runCurrent()
        repeat(10_000) { reports.offer(session, p, it.toLong(), it % 2 == 0, "Playing/Progress") }
        reports.offer(session, p, 200, true, "Playing/Progress")
        runCurrent()
        assertEquals(listOf("Playing"), sent.map { it.event })
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("Playing", "Playing/Progress"), sent.map { it.event })
        assertEquals(200L, sent.last().positionMs)
        assertTrue(sent.last().paused)
        reports.offer(session, p, 200, true, "Playing/Stopped")
        runCurrent()
        assertEquals("Playing/Stopped", sent.last().event)
        assertEquals(3, sent.size)
    }

    @Test fun stopSupersedesQueuedProgressButWaitsForTheSingleInFlightRequest() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val gate = CompletableDeferred<Unit>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) {
            sent += it
            if (it.event == "Playing/Progress") gate.await()
        }
        val p = playback()
        reports.offer(session, p, 0, false, "Playing")
        reports.offer(session, p, 500, false, "Playing/Progress")
        runCurrent()
        repeat(1_000) { reports.offer(session, p, 1_000L + it, false, "Playing/Progress") }
        reports.offer(session, p, 100, true, "Playing/Stopped")
        reports.offer(session, p, 9_999, false, "Playing/Progress")
        runCurrent()
        assertEquals(2, sent.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("Playing", "Playing/Progress", "Playing/Stopped"), sent.map { it.event })
        assertEquals(100L, sent.last().positionMs)
        assertTrue(sent.last().paused)
    }

    @Test fun duplicateStartStopAndLateProgressCannotReopenTheSamePlayback() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) { sent += it }
        val p = playback()
        repeat(20) { reports.offer(session, p, 0, false, "Playing") }
        runCurrent()
        repeat(20) { reports.offer(session, p, 3_000, true, "Playing/Stopped") }
        runCurrent()
        reports.offer(session, p, 4_000, false, "Playing/Progress")
        reports.offer(session, p, 0, false, "Playing")
        runCurrent()
        assertEquals(listOf("Playing", "Playing/Stopped"), sent.map { it.event })
    }

    @Test fun negotiationOrPreparationWithoutActualPlaybackDoesNotReportAPhantomSession() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) { sent += it }
        val p = playback()
        reports.offer(session, p, 0, true, "Playing/Progress")
        reports.offer(session, p, 0, true, "Playing/Stopped")
        runCurrent()
        assertTrue(sent.isEmpty())
        reports.offer(session, p, -10, false, "Playing")
        runCurrent()
        assertEquals(0L, sent.single().positionMs)
    }

    @Test fun replacementClosesTheOldSessionAtItsLastObservedPositionBeforeTheNewStart() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) { sent += it }
        val first = playback("first")
        val next = playback("next")
        reports.offer(session, first, 0, false, "Playing")
        reports.offer(session, first, 750, true, "Playing/Progress")
        runCurrent()
        reports.offer(session, next, 100, false, "Playing")
        runCurrent()
        assertEquals(listOf("Playing", "Playing/Progress", "Playing/Stopped", "Playing"), sent.map { it.event })
        assertEquals(listOf("first", "first", "first", "next"), sent.map { it.playback.item.id })
        assertEquals(750L, sent[2].positionMs)
        assertTrue(sent[2].paused)
    }

    @Test fun rapidTitleChangesRetainTheDispatchedSessionsStopAndOnlyThreeUnsentSuccessors() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val gate = CompletableDeferred<Unit>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) {
            sent += it
            if (sent.size == 1) gate.await()
        }
        reports.offer(session, playback("first"), 0, false, "Playing")
        runCurrent()
        repeat(1_000) { index ->
            val p = playback("next-$index")
            reports.offer(session, p, 0, false, "Playing")
            reports.offer(session, p, 5_000, false, "Playing/Progress")
            reports.offer(session, p, 5_000, true, "Playing/Stopped")
        }
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("first", "next-997", "next-998", "next-999"), sent.filter { it.event == "Playing" }.map { it.playback.item.id })
        assertEquals(8, sent.size)
        sent.chunked(2).forEach { pair ->
            assertEquals(listOf("Playing", "Playing/Stopped"), pair.map { it.event })
            assertSame(pair[0].playback, pair[1].playback)
        }
    }

    @Test fun aBlockedStopAllowsAtMostFourEntirelyUnsentSuccessors() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val gate = CompletableDeferred<Unit>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) {
            sent += it
            if (it.playback.item.id == "first" && it.event == "Playing/Stopped") gate.await()
        }
        val first = playback("first")
        reports.offer(session, first, 0, false, "Playing")
        reports.offer(session, first, 500, true, "Playing/Stopped")
        runCurrent()
        repeat(1_000) { index ->
            val p = playback("next-$index")
            reports.offer(session, p, 0, false, "Playing")
            reports.offer(session, p, 500, true, "Playing/Stopped")
        }
        runCurrent()
        assertEquals(2, sent.size)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("first", "next-996", "next-997", "next-998", "next-999"),
            sent.filter { it.event == "Playing" }.map { it.playback.item.id })
        assertEquals(10, sent.size)
        sent.chunked(2).forEach { pair ->
            assertEquals(listOf("Playing", "Playing/Stopped"), pair.map { it.event })
            assertSame(pair[0].playback, pair[1].playback)
        }
    }

    @Test fun failedOrUncertainAcknowledgementsAreNotRetriedAndDoNotBlockSubsequentReports() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) {
            sent += it
            throw IOException("Fixture report unavailable")
        }
        val first = playback("first")
        reports.offer(session, first, 0, false, "Playing")
        runCurrent()
        reports.offer(session, first, 500, true, "Playing/Progress")
        runCurrent()
        reports.offer(session, first, 500, true, "Playing/Stopped")
        val next = playback("next")
        reports.offer(session, next, 0, false, "Playing")
        runCurrent()
        assertEquals(listOf("Playing", "Playing/Progress", "Playing/Stopped", "Playing"), sent.map { it.event })
        assertTrue(backgroundScope.coroutineContext[Job]!!.isActive)
    }

    @Test fun closeCancelsInFlightWorkDiscardsPendingEventsAndRejectsOldCallbacks() = runTest {
        val sent = mutableListOf<PlaybackReport>()
        val cancelled = CompletableDeferred<Unit>()
        val reports = PlaybackReports(backgroundScope, StandardTestDispatcher(testScheduler)) {
            sent += it
            try { CompletableDeferred<Unit>().await() } finally { cancelled.complete(Unit) }
        }
        val p = playback()
        reports.offer(session, p, 0, false, "Playing")
        runCurrent()
        reports.offer(session, p, 1_000, true, "Playing/Stopped")
        reports.close()
        reports.offer(session, playback("late"), 0, false, "Playing")
        runCurrent()
        assertTrue(cancelled.isCompleted)
        assertEquals(1, sent.size)
    }

    @Test fun ownerDisposalCancelsTheSenderWithoutWaitingForTheNetwork() = runTest {
        val owner = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        val cancelled = CompletableDeferred<Unit>()
        val reports = PlaybackReports(owner, StandardTestDispatcher(testScheduler)) {
            try { CompletableDeferred<Unit>().await() } finally { cancelled.complete(Unit) }
        }
        val p = playback()
        reports.offer(session, p, 0, false, "Playing")
        runCurrent()
        reports.offer(session, p, 500, true, "Playing/Stopped")
        owner.cancel()
        runCurrent()
        assertTrue(cancelled.isCompleted)
    }
}
