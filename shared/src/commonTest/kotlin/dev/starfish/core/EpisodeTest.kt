package dev.starfish.core

import kotlin.test.*

class EpisodeTest {
    private val current =
        MediaItem(
            "e2",
            "The Crossing",
            type = "Episode",
            seriesId = "series",
            season = 1,
            episode = 2,
        )
    private val next = current.copy(id = "e3", name = "The Signal", episode = 3)

    @Test
    fun continuationRequiresTheCurrentIdentityAndConsecutiveEpisode() {
        assertEquals(next.id, followingEpisode(current, listOf(current, next))?.item?.id)
        assertEquals(true, followingEpisode(current, listOf(current, next))?.canAutoplay)
        assertNull(followingEpisode(current, listOf(next)))
        assertNull(
            followingEpisode(current, listOf(current, next.copy(seriesId = "another-series")))
        )
        assertNull(followingEpisode(current, listOf(current, next.copy(episode = 4))))
        assertNull(followingEpisode(current.copy(episode = null), listOf(current, next)))
    }

    @Test
    fun missingAndOfflineItemsCannotBecomePlaybackCandidates() {
        for (location in listOf("Virtual", "Offline")) assertNull(
            followingEpisode(current, listOf(current, next.copy(location = location)))
        )
        assertNull(followingEpisode(current, listOf(current)))
        assertNull(followingEpisode(current, listOf(current, next.copy(type = "Series"))))
    }

    @Test
    fun playerIdentityDistinguishesEpisodesWhileBrowseTitleStaysSeriesLevel() {
        val first = current.copy(seriesName = "A Series")
        val second = next.copy(seriesName = "A Series")
        assertEquals(first.title, second.title)
        assertEquals("A Series · S1 · E2 · The Crossing", first.playbackTitle)
        assertEquals("A Series · S1 · E3 · The Signal", second.playbackTitle)
        assertEquals("A Series · S1 · E2–3 · The Crossing", first.copy(episodeEnd = 3).playbackTitle)
    }

    @Test
    fun playerIdentityOmitsUnknownMetadataAndDoesNotRepeatTheEpisodeName() {
        assertEquals("The Crossing · S1 · E2", current.playbackTitle)
        assertEquals("The Crossing", current.copy(season = null, episode = null).playbackTitle)
        assertEquals("The Crossing · S1 · E2", current.copy(seriesName = current.name).playbackTitle)
        assertEquals("The Crossing", current.copy(type = "Movie").playbackTitle)
    }

    @Test
    fun watchedFlagsDoNotEraseAnUnfinishedReplayAndInvalidPositionsAreClamped() {
        val resumed = current.copy(userData = UserData(positionTicks = 600_000_000))
        assertEquals(600_000_000L, resumed.resumeTicks)
        assertEquals(
            600_000_000L,
            resumed.copy(userData = resumed.userData.copy(played = true)).resumeTicks,
        )
        assertEquals(0L, resumed.copy(userData = UserData(positionTicks = -1)).resumeTicks)
    }

    @Test
    fun combinedEpisodesUseTheirActualEndNumberAndNewSeasonsRequireConfirmation() {
        val combined = current.copy(episodeEnd = 3)
        assertEquals(
            true,
            followingEpisode(combined, listOf(combined, next.copy(episode = 4)))?.canAutoplay,
        )
        assertNull(followingEpisode(combined, listOf(combined, next)))
        val newSeason = next.copy(season = 2, episode = 1)
        assertEquals(newSeason.id, followingEpisode(current, listOf(current, newSeason))?.item?.id)
        assertEquals(false, followingEpisode(current, listOf(current, newSeason))?.canAutoplay)
        assertNull(followingEpisode(current, listOf(current, newSeason.copy(season = 3))))
        assertEquals("S1 · E2–3", combined.episodeLabel())
        assertEquals("", current.copy(season = null, episode = null).episodeLabel())
    }
}
