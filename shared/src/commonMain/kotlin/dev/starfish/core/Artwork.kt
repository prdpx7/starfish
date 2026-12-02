package dev.starfish.core

/** Artwork roles describe the surface, not interchangeable crops of the same image. */
enum class ArtworkRole { POSTER, BACKDROP, THUMBNAIL, LOGO }

data class ArtworkSource(val itemId: String, val type: String, val tag: String, val portrait: Boolean = false)

fun MediaItem.artwork(role: ArtworkRole): ArtworkSource? {
    fun own(type: String, portrait: Boolean = false) = imageTags[type]?.takeIf(String::isNotBlank)
        ?.let { ArtworkSource(id, type, it, portrait) }
    fun inherited(id: String?, type: String, tag: String?, portrait: Boolean = false) =
        if (!id.isNullOrBlank() && !tag.isNullOrBlank()) ArtworkSource(id, type, tag, portrait) else null
    fun backdrop() = backdropTags.firstOrNull()?.let { ArtworkSource(id, "Backdrop/0", it) }
        ?: inherited(parentBackdropId, "Backdrop/0", parentBackdropTags.firstOrNull())
    fun thumb() = own("Thumb") ?: inherited(parentThumbId, "Thumb", parentThumbTag)
        ?: inherited(seriesId, "Thumb", seriesThumbTag)
    fun poster() = (if (type == "Episode") inherited(seriesId, "Primary", seriesImageTag, true) else null)
        ?: own("Primary", primaryImageAspectRatio?.let { it < 1.0 } ?: (type != "Episode"))
    return when (role) {
        ArtworkRole.LOGO -> own("Logo") ?: inherited(parentLogoId, "Logo", parentLogoTag)
        ArtworkRole.POSTER -> poster() ?: backdrop()
        ArtworkRole.BACKDROP -> backdrop() ?: thumb() ?: poster()
        ArtworkRole.THUMBNAIL -> (if (type == "Episode") own("Primary") else null)
            ?: thumb() ?: backdrop() ?: poster()
    }
}
