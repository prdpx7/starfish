package dev.starfish.core

private val minorWords = setOf("the", "and", "of", "a", "an")
private fun words(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

/** Plain words only: indexers match punctuation inconsistently. */
fun releaseQuery(title: String): String = words(title).joinToString(" ")

/** Every significant word of the requested title must appear; owner judgment covers editions and years. */
fun matchesRequestedTitle(requested: String, release: String): Boolean {
    val wanted = words(requested).filter { it !in minorWords }
    val present = words(release).toSet()
    return wanted.isNotEmpty() && wanted.all { it in present }
}

private val languageWords = mapOf(
    "hindi" to "Hindi", "hin" to "Hindi", "english" to "English", "eng" to "English", "en" to "English",
    "tamil" to "Tamil", "tam" to "Tamil", "telugu" to "Telugu", "tel" to "Telugu",
    "russian" to "Russian", "rus" to "Russian", "japanese" to "Japanese", "jpn" to "Japanese",
)

/** Languages a release title advertises. Display these as claims; only the downloaded file proves its tracks. */
fun titleLanguageClaims(title: String): List<String> = words(title).mapNotNull(languageWords::get).distinct()

/** Vertical resolution a release title claims ("2160p", "4K", "UHD"), for results Radarr did not parse. */
fun titleResolution(title: String): Int? {
    val w = words(title)
    w.firstNotNullOfOrNull { Regex("(\\d{3,4})p").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }?.let { return it }
    return if ("4k" in w || "uhd" in w) 2160 else null
}

/**
 * Release order for the owner: Radarr's accepted releases, then its rejected ones, then Prowlarr-only results.
 * Inside each group the best quality comes first (Radarr's profile rank, or the title's resolution when Radarr
 * did not parse it), and among equal quality the release with the most seeders.
 */
fun rankReleases(candidates: List<ReleaseCandidate>): List<ReleaseCandidate> = candidates.sortedWith(
    compareBy<ReleaseCandidate>({ if (!it.fromRadarr) 2 else if (it.approved) 0 else 1 })
        .thenByDescending { if (it.fromRadarr) it.qualityWeight ?: -1 else titleResolution(it.title) ?: -1 }
        .thenByDescending { it.seeders ?: -1 },
)

/** Short quality label for a release row: Radarr's name, else the resolution in the title. */
fun releaseQualityLabel(candidate: ReleaseCandidate): String? =
    candidate.qualityName?.takeIf { it.isNotBlank() && !it.equals("Unknown", true) }
        ?: titleResolution(candidate.title)?.let { "${it}p" }
