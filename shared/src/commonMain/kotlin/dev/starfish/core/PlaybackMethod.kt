package dev.starfish.core

import io.ktor.http.Url

enum class PlayMethod(val wireValue: String, val displayName: String) {
    DIRECT_PLAY("DirectPlay", "Direct play"),
    DIRECT_STREAM("DirectStream", "Direct stream"),
    TRANSCODE("Transcode", "Transcoding"),
}

/** Classify the selected request, not a source's list of possible playback capabilities. */
internal fun negotiatedPlayMethod(direct: Boolean, source: MediaSource, url: String): PlayMethod? {
    if (direct) return PlayMethod.DIRECT_PLAY
    val parameters = Url(url).parameters
    fun value(name: String) = parameters.entries().firstOrNull { it.key.equals(name, true) }
        ?.value?.singleOrNull()?.lowercase()
    val video = value("VideoCodec")
    val audio = value("AudioCodec")
    val noAudio = source.streams.any { it.type == "Video" } && source.streams.none { it.type == "Audio" }
    if (video == "copy" && (audio == "copy" || (audio == null && noAudio))) return PlayMethod.DIRECT_STREAM
    // A requested codec with stream-copy allowed is not proof that the server will re-encode.
    if (!video.isNullOrBlank() && video != "copy" && value("AllowVideoStreamCopy") == "false")
        return PlayMethod.TRANSCODE
    if (!audio.isNullOrBlank() && audio != "copy" && value("AllowAudioStreamCopy") == "false")
        return PlayMethod.TRANSCODE
    return null
}
