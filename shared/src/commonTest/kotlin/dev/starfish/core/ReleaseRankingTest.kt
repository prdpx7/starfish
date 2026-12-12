package dev.starfish.core

import kotlin.test.Test
import kotlin.test.assertEquals

class ReleaseRankingTest {
    private fun radarr(id: String, weight: Int, seeders: Int, approved: Boolean = true) =
        ReleaseCandidate(id, 1, id, seeders = seeders, protocol = "torrent", fromRadarr = true, approved = approved,
            qualityName = "Q$weight", qualityWeight = weight)
    private fun prowlarr(title: String, seeders: Int) = ReleaseCandidate(title, 2, title, seeders = seeders, protocol = "torrent")

    @Test fun bestQualityFirstThenMostSeeders() {
        val ranked = rankReleases(listOf(
            radarr("1080-busy", 1800, 900), radarr("2160-slow", 3100, 12), radarr("2160-busy", 3100, 400),
            radarr("rejected-2160", 3100, 5000, approved = false),
            prowlarr("Film 720p", 50), prowlarr("Film 2160p UHD", 3), prowlarr("Film 4K", 30),
        ))
        assertEquals(listOf("2160-busy", "2160-slow", "1080-busy", "rejected-2160", "Film 4K", "Film 2160p UHD", "Film 720p"),
            ranked.map { it.guid })
    }

    @Test fun qualityLabelPrefersRadarrsNameThenTheTitle() {
        assertEquals("Bluray-2160p", releaseQualityLabel(radarr("x", 1, 1).copy(qualityName = "Bluray-2160p")))
        assertEquals("1080p", releaseQualityLabel(prowlarr("Film.2008.1080p.WEB", 1)))
        assertEquals(null, releaseQualityLabel(prowlarr("Film 2008", 1)))
    }
}
