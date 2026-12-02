package dev.starfish.core

import kotlin.test.*

class AcquisitionTest {
    @Test
    fun emptyQueueDoesNotProveNoRelease() {
        assertEquals(AcquisitionStage.REQUESTED, acquisitionStage(AcquisitionObservation()))
        assertEquals(
            AcquisitionStage.SEARCHING,
            acquisitionStage(AcquisitionObservation(searchStarted = true)),
        )
        assertEquals(
            AcquisitionStage.INDEXER_ERROR,
            acquisitionStage(
                AcquisitionObservation(
                    searchComplete = true,
                    indexersHealthy = false,
                    releaseCount = 0,
                )
            ),
        )
        assertEquals(
            AcquisitionStage.NOT_FOUND,
            acquisitionStage(
                AcquisitionObservation(
                    searchComplete = true,
                    indexersHealthy = true,
                    releaseCount = 0,
                )
            ),
        )
    }

    @Test
    fun rejectedAndUnavailableAreDifferent() {
        assertEquals(
            AcquisitionStage.REJECTED,
            acquisitionStage(
                AcquisitionObservation(searchComplete = true, releaseCount = 8, acceptedCount = 0)
            ),
        )
        assertNotEquals(
            AcquisitionStage.NOT_FOUND,
            acquisitionStage(AcquisitionObservation(searchComplete = true, releaseCount = 0)),
        )
    }

    @Test
    fun transferCompletionDoesNotEnablePlayback() {
        assertEquals(
            AcquisitionStage.IMPORTING,
            acquisitionStage(AcquisitionObservation(downloaded = true)),
        )
        assertEquals(
            AcquisitionStage.IMPORT_FAILED,
            acquisitionStage(AcquisitionObservation(downloaded = true, importFailed = true)),
        )
        assertEquals(
            AcquisitionStage.SCANNING,
            acquisitionStage(AcquisitionObservation(downloaded = true, imported = true)),
        )
        assertEquals(
            AcquisitionStage.READY,
            acquisitionStage(AcquisitionObservation(playable = true)),
        )
        assertEquals(
            AcquisitionStage.UNKNOWN,
            acquisitionStage(AcquisitionObservation(playable = true, stale = true)),
        )
    }

    @Test
    fun progressIsBoundedAndEpisodeIdentityIsPreserved() {
        val item =
            MediaItem(
                id = "episode-2",
                name = "Episode two",
                type = "Episode",
                runtimeTicks = 100,
                userData = UserData(positionTicks = 150),
                seriesId = "series-1",
                episode = 2,
            )
        assertEquals(1f, item.progress)
        assertEquals("episode-2", item.id)
        assertEquals(0f, item.copy(runtimeTicks = 0).progress)
    }

    @Test
    fun serverAddressesNeedAnExplicitHttpScheme() {
        assertEquals("http://library.local:8096/base", serverUrl(" http://library.local:8096/base/ "))
        for (address in listOf("jellyfin.local", "192.168.1.20:8096", "//library.local", "/library", "http:library.local")) {
            val failure = assertFailsWith<IllegalArgumentException>(address) { serverUrl(address) }
            assertEquals("Include http:// or https:// in the server address.", failure.message)
        }
    }

    @Test
    fun credentialsAndQueriesAreNotServerAddresses() {
        assertEquals("https://example.com/jellyfin", serverUrl(" https://example.com/jellyfin/ "))
        assertFails { serverUrl("https://user:password@example.com") }
        assertFails { serverUrl("https://example.com?api_key=example") }
        assertFails { serverUrl("file:///tmp/media") }
    }
}
