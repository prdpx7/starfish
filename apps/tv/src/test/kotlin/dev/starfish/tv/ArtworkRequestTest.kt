package dev.starfish.tv

import androidx.test.core.app.ApplicationProvider
import dev.starfish.core.MediaItem
import dev.starfish.core.Session
import dev.starfish.platform.artworkRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtworkRequestTest {
    private val session = Session("https://fixture.invalid/jellyfin", "fixture-token", "viewer", "Viewer", "device")
    private val episode = MediaItem("episode", "The Crossing", type = "Episode", seriesId = "series", seriesImageTag = "poster",
        parentBackdropId = "parent", parentBackdropTags = listOf("landscape"))
    private fun request(item: MediaItem, backdrop: Boolean = true, viewer: Session = session) =
        artworkRequest(ApplicationProvider.getApplicationContext(), item, viewer, backdrop, 900)

    @Test fun episodeUsesInheritedBackdropAndSeriesPosterWithoutInventingOwnImageUrls() {
        assertTrue(request(episode)!!.data.toString().contains("/Items/parent/Images/Backdrop/0?"))
        assertTrue(request(episode, false)!!.data.toString().contains("/Items/series/Images/Primary?"))
        assertTrue(request(episode.copy(backdropTags = listOf("own")))!!.data.toString().contains("/Items/episode/Images/Backdrop/0?"))
        assertTrue(request(episode.copy(parentBackdropTags = emptyList()))!!.data.toString().contains("/Items/series/Images/Primary?"))
    }
    @Test fun movieFallsBackToItsPosterAndMissingTagsDoNotTriggerBrokenRequests() {
        assertTrue(request(MediaItem("movie", "Movie", imageTags = mapOf("Primary" to "poster")))!!.data.toString().contains("/Items/movie/Images/Primary?"))
        assertNull(request(MediaItem("empty", "No artwork")))
        assertNull(request(episode.copy(parentBackdropTags = emptyList(), seriesImageTag = null)))
    }
    @Test fun credentialsStayInHeadersAndImageCachesAreViewerScopedButNotTokenScoped() {
        val first = request(episode)!!
        val rotated = request(episode, viewer = session.copy(token = "rotated-fixture-token"))!!
        val other = request(episode, viewer = session.copy(userId = "other-viewer"))!!
        assertEquals("fixture-token", tokenOf(first.headers["Authorization"]))
        assertEquals("rotated-fixture-token", tokenOf(rotated.headers["Authorization"]))
        assertFalse(first.data.toString().contains(session.token))
        assertFalse(first.diskCacheKey!!.contains(session.token))
        assertEquals(first.diskCacheKey, rotated.diskCacheKey)
        assertNotEquals(first.diskCacheKey, other.diskCacheKey)
    }
}
