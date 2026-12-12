package dev.starfish.core

import kotlin.test.Test
import kotlin.test.assertEquals

class HomeLayoutTest {
    private fun film(id: String, vararg genres: String, rating: Double? = null, position: Long = 0, played: Boolean = false,
        minutes: Long? = null) =
        MediaItem(id, id, genres = genres.toList(), communityRating = rating, runtimeTicks = minutes?.let { it * 600_000_000 },
            userData = UserData(positionTicks = position, played = played))

    @Test fun spotlightIsTheNewestTitleNotYetStarted() {
        val started = film("started", position = 5)
        val watched = film("watched", played = true)
        val fresh = film("fresh")
        assertEquals("fresh", homeFeatured(listOf(started, watched, fresh), listOf(started))?.id)
        assertEquals("started", homeFeatured(listOf(started, watched), listOf(started))?.id)
    }

    @Test fun shelvesShowTheNewestThenTheLargestGenresBestRatedFirst() {
        val items = listOf(
            film("a", "Thriller", "Drama", rating = 6.0), film("b", "Drama", rating = 8.0), film("c", "Science Fiction", "Drama", rating = 7.0),
            film("d", "Thriller", rating = 9.0), film("e", "Thriller", "Science Fiction"), film("f", "Science Fiction", "Comedy"),
        )
        val shelves = homeShelves(items, newest = 2)
        assertEquals(listOf("New in your library", "Dramas", "Sci-fi", "Thrillers"), shelves.map { it.title })
        assertEquals(listOf("a", "b"), shelves[0].items.map { it.id })
        assertEquals(listOf("b", "c", "a"), shelves[1].items.map { it.id })
        assertEquals(listOf("d", "a", "e"), shelves[3].items.map { it.id })
    }

    @Test fun newRowNeverRepeatsTheHeroOrWhatIsInProgress() {
        val resumed = film("resumed", position = 5)
        val hero = film("hero")
        val items = listOf(resumed, hero, film("x"), film("y"))
        val new = homeShelves(items, resume = listOf(resumed), featured = hero).first { it.key == "new" }
        assertEquals(listOf("x", "y"), new.items.map { it.id })
    }

    @Test fun becauseYouWatchedPrefersTheMostSharedGenresAndSkipsWatchedTitles() {
        val anchor = film("anchor", "Drama", "Mystery", position = 5)
        val items = listOf(anchor, film("one", "Drama", rating = 9.0), film("both", "Drama", "Mystery", rating = 5.0),
            film("seen", "Drama", "Mystery", played = true), film("other", "Comedy"), film("two", "Mystery", rating = 7.0))
        val because = homeShelves(items, resume = listOf(anchor)).first { it.key == "because" }
        assertEquals("Because you watched anchor", because.title)
        assertEquals(listOf("both", "one", "two"), because.items.map { it.id })
    }

    @Test fun shortRowHoldsUnwatchedFilmsUnderTwoHours() {
        val items = listOf(film("long", minutes = 150), film("a", minutes = 95, rating = 6.0), film("b", minutes = 120, rating = 8.0),
            film("c", minutes = 88), film("seen", minutes = 90, played = true))
        val short = homeShelves(items).first { it.key == "short" }
        assertEquals(listOf("b", "a", "c"), short.items.map { it.id })
    }

    @Test fun addedLabelCountsWholeDays() {
        val now = 20_000L * 86_400_000 + 5_000
        assertEquals("Added today", addedLabel("2024-10-04T01:00:00.0000000Z", now))
        assertEquals("Added yesterday", addedLabel("2024-10-03T23:00:00Z", now))
        assertEquals("Added 3 days ago", addedLabel("2024-10-01", now))
        assertEquals(null, addedLabel("2024-01-01", now))
        assertEquals(null, addedLabel(null, now))
    }

    @Test fun briefOverviewEndsOnAWholeSentenceOrWord() {
        assertEquals("Short.", briefOverview("Short."))
        assertEquals("First one. Second one.", briefOverview("First one. Second one. Third sentence runs long.", limit = 25))
        assertEquals("Follow the mythic journey…", briefOverview("Follow the mythic journey of Paul Atreides", limit = 28))
    }
}
