package dev.starfish.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Session(
    val server: String,
    val token: String,
    val userId: String,
    val userName: String,
    val deviceId: String,
    val seerrUrl: String? = null,
    val seerrCookie: String? = null,
    val seerrUserId: Int? = null,
    val radarr: ApiConnection? = null,
    val prowlarr: ApiConnection? = null,
    val downloader: DownloadConnection? = null,
    val proxyOrigin: String? = null,
) {
    val seerrConnected: Boolean get() = seerrUrl != null && seerrCookie != null && seerrUserId != null
}

@Serializable
data class UserData(
    @SerialName("PlaybackPositionTicks") val positionTicks: Long = 0,
    @SerialName("Played") val played: Boolean = false,
    @SerialName("IsFavorite") val favorite: Boolean = false,
)

@Serializable
data class MediaItem(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String,
    @SerialName("Type") val type: String = "Movie",
    @SerialName("Overview") val overview: String = "",
    @SerialName("ProductionYear") val year: Int? = null,
    @SerialName("RunTimeTicks") val runtimeTicks: Long? = null,
    @SerialName("UserData") val userData: UserData = UserData(),
    @SerialName("SeriesName") val seriesName: String? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("IndexNumber") val episode: Int? = null,
    @SerialName("ParentIndexNumber") val season: Int? = null,
    @SerialName("IndexNumberEnd") val episodeEnd: Int? = null,
    @SerialName("LocationType") val location: String? = null,
    @SerialName("ImageTags") val imageTags: Map<String, String> = emptyMap(),
    @SerialName("BackdropImageTags") val backdropTags: List<String> = emptyList(),
    @SerialName("ParentBackdropItemId") val parentBackdropId: String? = null,
    @SerialName("ParentBackdropImageTags") val parentBackdropTags: List<String> = emptyList(),
    @SerialName("SeriesPrimaryImageTag") val seriesImageTag: String? = null,
    @SerialName("ProviderIds") val providerIds: Map<String, String> = emptyMap(),
    @SerialName("PrimaryImageAspectRatio") val primaryImageAspectRatio: Double? = null,
    @SerialName("ParentThumbItemId") val parentThumbId: String? = null,
    @SerialName("ParentThumbImageTag") val parentThumbTag: String? = null,
    @SerialName("SeriesThumbImageTag") val seriesThumbTag: String? = null,
    @SerialName("ParentLogoItemId") val parentLogoId: String? = null,
    @SerialName("ParentLogoImageTag") val parentLogoTag: String? = null,
    @SerialName("Chapters") val chapters: List<Chapter> = emptyList(),
    @SerialName("MediaStreams") val streams: List<MediaStream> = emptyList(),
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("People") val people: List<Person> = emptyList(),
    @SerialName("Taglines") val taglines: List<String> = emptyList(),
    @SerialName("OfficialRating") val officialRating: String? = null,
    @SerialName("CommunityRating") val communityRating: Double? = null,
    @SerialName("DateCreated") val dateCreated: String? = null,
) {
    /** People by credit, in Jellyfin's billing order. */
    fun credited(type: String): List<String> = people.filter { it.type == type }.map { it.name }.filter(String::isNotBlank).distinct()

    /** Distinct audio language codes Jellyfin reports for the default source; empty when unknown. */
    val audioLanguages: List<String>
        get() = streams.filter { it.type == "Audio" }.mapNotNull { it.language?.lowercase()?.takeIf { code -> code.isNotBlank() && code != "und" } }.distinct()

    val title: String
        get() = seriesName ?: name

    /** Player/end screens need episode identity, not the series-only browse title. */
    val playbackTitle: String
        get() = if (type == "Episode")
            listOf(title, episodeLabel(), name.takeIf { it != title }.orEmpty())
                .filter(String::isNotBlank).joinToString(" · ")
        else title

    val resumeTicks: Long
        get() = userData.positionTicks.coerceAtLeast(0)

    val progress: Float
        get() =
            runtimeTicks
                ?.takeIf { it > 0 }
                ?.let { (userData.positionTicks.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }
                ?: 0f
}

@Serializable
data class Chapter(
    @SerialName("StartPositionTicks") val startTicks: Long = 0,
    @SerialName("Name") val name: String = "",
)

@Serializable
data class Season(
    @SerialName("Id") val id: String,
    @SerialName("Name") val name: String,
    @SerialName("IndexNumber") val number: Int? = null,
)

@Serializable data class SeasonPage(@SerialName("Items") val items: List<Season> = emptyList())

data class EpisodeContinuation(val item: MediaItem, val canAutoplay: Boolean)

fun followingEpisode(current: MediaItem, items: List<MediaItem>): EpisodeContinuation? {
    if (current.type != "Episode" || current.seriesId == null) return null
    if (items.firstOrNull()?.id != current.id) return null
    val next = items.getOrNull(1) ?: return null
    if (next.id == current.id || next.type != "Episode" || next.seriesId != current.seriesId)
        return null
    if (next.location in setOf("Virtual", "Offline")) return null
    val season = current.season ?: return null
    val last = current.episodeEnd ?: current.episode ?: return null
    val consecutive = next.season == season && next.episode == last + 1
    val newSeason = season > 0 && next.season == season + 1 && next.episode == 1
    return if (consecutive || newSeason) EpisodeContinuation(next, canAutoplay = consecutive)
    else null
}

fun MediaItem.episodeLabel(): String =
    listOfNotNull(
            season?.let { "S$it" },
            episode?.let { start ->
                if (episodeEnd != null && episodeEnd > start) "E$start–$episodeEnd" else "E$start"
            },
        )
        .joinToString(" · ")

@Serializable
data class Person(
    @SerialName("Name") val name: String = "",
    @SerialName("Role") val role: String? = null,
    @SerialName("Type") val type: String = "",
)

@Serializable
data class ItemPage(
    @SerialName("Items") val items: List<MediaItem> = emptyList(),
    @SerialName("TotalRecordCount") val total: Int = 0,
)

@Serializable
data class MediaSource(
    @SerialName("Id") val id: String,
    @SerialName("SupportsDirectPlay") val directPlay: Boolean = false,
    @SerialName("SupportsDirectStream") val directStream: Boolean = false,
    @SerialName("TranscodingUrl") val transcodingUrl: String? = null,
    @SerialName("RequiredHttpHeaders") val headers: Map<String, String> = emptyMap(),
    @SerialName("MediaStreams") val streams: List<MediaStream> = emptyList(),
    @SerialName("DefaultSubtitleStreamIndex") val defaultSubtitleIndex: Int? = null,
    @SerialName("DefaultAudioStreamIndex") val defaultAudioIndex: Int? = null,
)

/** A source audio stream the server can deliver when the player does not receive the original file. */
/** [label] is Jellyfin's full display title; [language] and [channels] let clients show a short name. */
data class AudioChoice(val index: Int, val label: String, val language: String? = null, val channels: Int? = null)

@Serializable
data class MediaStream(
    @SerialName("Index") val index: Int = -1,
    @SerialName("Type") val type: String = "",
    @SerialName("Codec") val codec: String = "",
    @SerialName("Language") val language: String? = null,
    @SerialName("DisplayTitle") val displayTitle: String = "",
    @SerialName("DeliveryMethod") val deliveryMethod: String? = null,
    @SerialName("DeliveryUrl") val deliveryUrl: String? = null,
    @SerialName("IsForced") val forced: Boolean = false,
    @SerialName("IsHearingImpaired") val hearingImpaired: Boolean = false,
    @SerialName("Channels") val channels: Int? = null,
    @SerialName("Width") val width: Int? = null,
    @SerialName("Height") val height: Int? = null,
    @SerialName("VideoRangeType") val videoRangeType: String? = null,
    @SerialName("RealFrameRate") val realFrameRate: Float? = null,
    @SerialName("AverageFrameRate") val averageFrameRate: Float? = null,
)

data class SubtitleTrack(
    val index: Int,
    val url: String,
    val mimeType: String,
    val label: String,
    val language: String? = null,
    val forced: Boolean = false,
    val hearingImpaired: Boolean = false,
)

@Serializable
data class PlaybackInfo(
    @SerialName("MediaSources") val sources: List<MediaSource> = emptyList(),
    @SerialName("PlaySessionId") val sessionId: String = "",
    @SerialName("ErrorCode") val errorCode: String? = null,
)

data class Playback(
    val item: MediaItem,
    val url: String,
    val sourceId: String,
    val playSessionId: String,
    val headers: Map<String, String>,
    val method: String,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val defaultSubtitleIndex: Int? = null,
    val subtitleNotice: String? = null,
    val server: String,
    val playMethod: PlayMethod? = null,
    /** Empty for direct play, where the player sees every track itself. */
    val audioChoices: List<AudioChoice> = emptyList(),
    val audioIndex: Int? = null,
    val compatible: Boolean = false,
    /** The server repackages the file (streams copied) because this device's parser refused the original. */
    val remux: Boolean = false,
    /** A compatible stream that copies the picture and converts only the audio. */
    val audioOnly: Boolean = false,
    /** The film's frame rate as the server measured it; 0 when unknown. Some containers (MKV) declare none. */
    val frameRate: Float = 0f,
) {
    // A negotiation creates a lifetime, even if the server reuses every descriptor field.
    // Do not conflate StateFlow updates or native binding keys. Copies are new lifetimes too.
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = super.hashCode()
}

enum class AcquisitionStage {
    REQUESTED,
    APPROVAL,
    SEARCHING,
    NOT_FOUND,
    REJECTED,
    INDEXER_ERROR,
    DOWNLOADING,
    STALLED,
    PAUSED,
    IMPORTING,
    IMPORT_FAILED,
    SCANNING,
    READY,
    UNKNOWN,
}

data class AcquisitionObservation(
    val stale: Boolean = false,
    val playable: Boolean = false,
    val approvalPending: Boolean = false,
    val searchStarted: Boolean = false,
    val searchComplete: Boolean = false,
    val indexersHealthy: Boolean? = null,
    val releaseCount: Int? = null,
    val acceptedCount: Int? = null,
    val downloadState: String? = null,
    val downloaded: Boolean = false,
    val importFailed: Boolean = false,
    val imported: Boolean = false,
)

fun acquisitionStage(o: AcquisitionObservation): AcquisitionStage =
    when {
        o.stale -> AcquisitionStage.UNKNOWN
        o.playable -> AcquisitionStage.READY
        o.importFailed -> AcquisitionStage.IMPORT_FAILED
        o.imported -> AcquisitionStage.SCANNING
        o.downloaded -> AcquisitionStage.IMPORTING
        o.downloadState == "paused" -> AcquisitionStage.PAUSED
        o.downloadState == "stalled" -> AcquisitionStage.STALLED
        o.downloadState == "downloading" -> AcquisitionStage.DOWNLOADING
        o.approvalPending -> AcquisitionStage.APPROVAL
        o.indexersHealthy == false -> AcquisitionStage.INDEXER_ERROR
        o.searchComplete && o.indexersHealthy == true && o.releaseCount == 0 ->
            AcquisitionStage.NOT_FOUND
        o.searchComplete && (o.releaseCount ?: 0) > 0 && o.acceptedCount == 0 ->
            AcquisitionStage.REJECTED
        o.searchStarted -> AcquisitionStage.SEARCHING
        else -> AcquisitionStage.REQUESTED
    }
