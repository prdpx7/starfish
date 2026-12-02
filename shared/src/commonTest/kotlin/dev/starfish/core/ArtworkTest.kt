package dev.starfish.core

import kotlin.test.*

class ArtworkTest {
    private val episode = MediaItem("episode", "Crossing", type = "Episode", seriesId = "series",
        imageTags = mapOf("Primary" to "scene"), seriesImageTag = "poster",
        parentBackdropId = "parent", parentBackdropTags = listOf("panorama"),
        parentThumbId = "thumb-parent", parentThumbTag = "thumb", parentLogoId = "logo-parent", parentLogoTag = "logo")

    @Test fun episodeUsesDifferentAssetsForScenePosterBackdropAndLogo() {
        assertEquals(ArtworkSource("episode", "Primary", "scene"), episode.artwork(ArtworkRole.THUMBNAIL))
        assertEquals(ArtworkSource("series", "Primary", "poster", true), episode.artwork(ArtworkRole.POSTER))
        assertEquals(ArtworkSource("parent", "Backdrop/0", "panorama"), episode.artwork(ArtworkRole.BACKDROP))
        assertEquals(ArtworkSource("logo-parent", "Logo", "logo"), episode.artwork(ArtworkRole.LOGO))
    }

    @Test fun missingEpisodeSceneFallsBackToParentThumbBeforeSeriesPoster() {
        val missing = episode.copy(imageTags = emptyMap())
        assertEquals("thumb-parent", missing.artwork(ArtworkRole.THUMBNAIL)?.itemId)
        assertEquals("series", missing.copy(parentThumbTag = null, parentBackdropTags = emptyList())
            .artwork(ArtworkRole.THUMBNAIL)?.itemId)
    }

    @Test fun ownBackdropAndLogoOverrideInheritedImages() {
        val own = episode.copy(backdropTags = listOf("own"), imageTags = episode.imageTags + ("Logo" to "own-logo"))
        assertEquals("episode", own.artwork(ArtworkRole.BACKDROP)?.itemId)
        assertEquals("own-logo", own.artwork(ArtworkRole.LOGO)?.tag)
    }

    @Test fun absentMetadataDoesNotInventARequestOrUseAPosterAsALogo() {
        val empty = MediaItem("empty", "Missing")
        ArtworkRole.entries.forEach { assertNull(empty.artwork(it)) }
        val poster = empty.copy(imageTags = mapOf("Primary" to "p"))
        assertTrue(poster.artwork(ArtworkRole.BACKDROP)!!.portrait)
        assertNull(poster.artwork(ArtworkRole.LOGO))
    }
}
