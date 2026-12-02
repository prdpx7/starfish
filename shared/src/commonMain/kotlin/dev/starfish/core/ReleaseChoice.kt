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
