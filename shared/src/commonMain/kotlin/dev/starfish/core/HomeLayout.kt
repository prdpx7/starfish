package dev.starfish.core

/** One Home row: a heading, its titles, and a stable key for focus restoration. */
data class HomeShelf(val key: String, val title: String, val items: List<MediaItem>)

/**
 * Home's spotlight: the newest title not yet started, so the hero shows something new instead of repeating
 * the first "Continue watching" card. Falls back to what is in progress, then to anything.
 */
fun homeFeatured(items: List<MediaItem>, resume: List<MediaItem>): MediaItem? =
    items.firstOrNull { it.resumeTicks == 0L && !it.userData.played && resume.none { r -> r.id == it.id } }
        ?: resume.firstOrNull() ?: items.firstOrNull()

private val genreNames = mapOf("Science Fiction" to "Sci-fi", "Sci-Fi" to "Sci-fi", "Thriller" to "Thrillers",
    "Comedy" to "Comedies", "Documentary" to "Documentaries", "Drama" to "Dramas", "Mystery" to "Mysteries",
    "Biography" to "Biographies", "Adventure" to "Adventures", "Romance" to "Romance", "Animation" to "Animation")

private const val TwoHours = 2L * 60 * 60 * 10_000_000

/**
 * Rows after "Continue watching", built from the library page already loaded (no extra requests).
 * [items] must be sorted newest first, as Jellyfin returns them for Home.
 *
 * - "New in your library": the newest additions, minus the hero and anything already in "Continue watching",
 *   so the top of Home never shows the same film twice.
 * - "Because you watched …": titles sharing the most genres with what you watched last.
 * - "Under 2 hours": unwatched titles for a shorter evening.
 * - The library's largest genres, best rated first.
 */
fun homeShelves(items: List<MediaItem>, resume: List<MediaItem> = emptyList(), featured: MediaItem? = null,
    newest: Int = 12, genres: Int = 5, minimum: Int = 3): List<HomeShelf> {
    if (items.isEmpty()) return emptyList()
    val above = (resume.map { it.id } + listOfNotNull(featured?.id)).toSet()
    val shelves = mutableListOf<HomeShelf>()
    items.filter { it.id !in above }.take(newest).takeIf { it.isNotEmpty() }
        ?.let { shelves += HomeShelf("new", "New in your library", it) }

    val anchor = resume.firstOrNull { it.type != "Episode" && it.genres.isNotEmpty() }
        ?: items.firstOrNull { it.userData.played && it.genres.isNotEmpty() }
    if (anchor != null) {
        val wanted = anchor.genres.toSet()
        val alike = items.asSequence()
            .filter { it.id != anchor.id && it.id != featured?.id && !it.userData.played }
            .map { it to it.genres.count(wanted::contains) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<MediaItem, Int>> { it.second }.thenByDescending { it.first.communityRating ?: 0.0 })
            .map { it.first }.take(16).toList()
        if (alike.size >= minimum) shelves += HomeShelf("because", "Because you watched ${anchor.title}", alike)
    }

    val short = items.filter { (it.runtimeTicks ?: 0) in 1..TwoHours && !it.userData.played && it.type != "Series" }
        .sortedByDescending { it.communityRating ?: 0.0 }
    val byGenre = linkedMapOf<String, MutableList<MediaItem>>()
    for (item in items) for (genre in item.genres.map { genreNames[it] ?: it }.distinct())
        byGenre.getOrPut(genre) { mutableListOf() } += item
    byGenre.entries.filter { it.value.size >= minimum }
        .sortedWith(compareByDescending<Map.Entry<String, MutableList<MediaItem>>> { it.value.size }.thenBy { it.key })
        .take(genres)
        .forEachIndexed { index, (genre, titles) ->
            shelves += HomeShelf("genre:$genre", genre, titles.sortedByDescending { it.communityRating ?: 0.0 })
            // A change of pace after the two biggest genres.
            if (index == 1 && short.size >= minimum) shelves += HomeShelf("short", "Under 2 hours", short)
        }
    if (shelves.none { it.key == "short" } && short.size >= minimum) shelves += HomeShelf("short", "Under 2 hours", short)
    return shelves
}

/**
 * Why the hero shows this title: "Added today", "Added 3 days ago". Falls back to a plain label once the
 * date is old or unknown. [nowMillis] is the current time in Unix milliseconds.
 */
fun addedLabel(dateCreated: String?, nowMillis: Long): String? {
    val days = dateCreated?.let(::epochDay) ?: return null
    val age = nowMillis / 86_400_000 - days
    return when {
        age < 0 -> null
        age == 0L -> "Added today"
        age == 1L -> "Added yesterday"
        age < 14 -> "Added $age days ago"
        else -> null
    }
}

/** Days since 1970-01-01 for an ISO date such as "2026-12-01T10:22:33.1234567Z". */
private fun epochDay(iso: String): Long? {
    val parts = iso.take(10).split('-')
    if (parts.size != 3) return null
    val y0 = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
    val d = parts[2].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
    // Howard Hinnant's days_from_civil.
    val y = if (m <= 2) y0 - 1 else y0
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468
}

/**
 * A synopsis that ends on a full sentence instead of an ellipsis mid-word. Keeps whole sentences up to
 * [limit] characters; a single long first sentence is cut at a word boundary.
 */
fun briefOverview(text: String, limit: Int = 180): String {
    val clean = text.trim().replace(Regex("\\s+"), " ")
    if (clean.length <= limit) return clean
    val sentences = Regex("[^.!?]+[.!?]+[\"”’)]*\\s*").findAll(clean).map { it.value }.toList()
    val kept = StringBuilder()
    for (sentence in sentences) {
        if (kept.length + sentence.trimEnd().length > limit) break
        kept.append(sentence)
    }
    if (kept.isNotBlank()) return kept.toString().trim()
    val cut = clean.take(limit).substringBeforeLast(' ').trimEnd(',', ';', ':', ' ', '-', '—')
    return "$cut…"
}
