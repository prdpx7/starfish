package dev.starfish.platform

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecProfileLevel as Levels
import android.media.MediaCodecList
import android.os.Build
import android.view.Display
import kotlinx.serialization.json.*

/** Limits from ONE decoder; never combine dimensions/profiles of incompatible decoders. */
data class VideoDecoderCapability(
    val mime: String, val hardware: Boolean, val width: Int, val height: Int,
    val profiles: List<Pair<Int, Int>>, val maxFrameRateAtSize: Double? = null,
)

private val videoCodecs = linkedMapOf("video/avc" to "h264", "video/hevc" to "hevc",
    "video/x-vnd.on2.vp9" to "vp9", "video/av01" to "av1")
private val audioCodecs = linkedMapOf("audio/mp4a-latm" to "aac", "audio/mpeg" to "mp3", "audio/flac" to "flac",
    "audio/opus" to "opus", "audio/vorbis" to "vorbis", "audio/ac3" to "ac3", "audio/eac3" to "eac3")

/** Formats the FFmpeg extension can decode, as Media3 MIME types, with the codec names Jellyfin reports for them. */
private val softwareAudioCodecs = linkedMapOf(
    "audio/vnd.dts" to listOf("dts", "dca"), "audio/vnd.dts.hd" to listOf("dts", "dca"),
    "audio/true-hd" to listOf("truehd", "mlp"), "audio/flac" to listOf("flac"), "audio/opus" to listOf("opus"),
    "audio/vorbis" to listOf("vorbis"), "audio/alac" to listOf("alac"), "audio/ac3" to listOf("ac3"),
    "audio/eac3" to listOf("eac3"), "audio/mpeg" to listOf("mp3"), "audio/mp4a-latm" to listOf("aac"))

fun deviceProfile(name: String = "Starfish Android", context: Context? = null): JsonObject {
    val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
    val video = decoders.flatMap { decoder ->
        videoCodecs.keys.mapNotNull { mime ->
            if (decoder.supportedTypes.none { it.equals(mime, true) }) return@mapNotNull null
            runCatching {
                val caps = decoder.getCapabilitiesForType(mime)
                val hardware = if (Build.VERSION.SDK_INT >= 29) decoder.isHardwareAccelerated && !decoder.isSoftwareOnly
                    else !decoder.name.startsWith("OMX.google.") && !decoder.name.startsWith("c2.android.") &&
                        decoder.name.startsWith("OMX.")
                // Candidate pairs, not independent maxima. Software availability never advertises UHD.
                val sizes = listOf(3840 to 2160, 2560 to 1440, 1920 to 1080, 1280 to 720, 720 to 480)
                val size = sizes.firstOrNull { (w, h) -> (hardware || w <= 1920) && caps.videoCapabilities.isSizeSupported(w, h) &&
                    (w <= 1920 || caps.videoCapabilities.areSizeAndRateSupported(w, h, 24.0)) }
                    ?: return@mapNotNull null
                val rate = caps.videoCapabilities.getSupportedFrameRatesFor(size.first, size.second).upper
                VideoDecoderCapability(mime, hardware, size.first, size.second, caps.profileLevels.map { it.profile to it.level }, rate)
            }.getOrNull()
        }
    }
    val platformAudio = audioCodecs.filterKeys { mime -> decoders.any { d -> d.supportedTypes.any { it.equals(mime, true) } } }.values
    // Formats the bundled FFmpeg decoder handles on this device, for any the platform lacks.
    val softwareAudio = runCatching {
        if (!androidx.media3.decoder.ffmpeg.FfmpegLibrary.isAvailable()) emptyList()
        else softwareAudioCodecs.filterKeys(androidx.media3.decoder.ffmpeg.FfmpegLibrary::supportsFormat).values.flatten()
    }.getOrDefault(emptyList())
    val audio = (platformAudio + softwareAudio).distinct()
    val hdr = runCatching {
        context?.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.hdrCapabilities?.supportedHdrTypes?.toSet().orEmpty()
    }.getOrDefault(emptySet())
    return buildDeviceProfile(name, video, audio, hdr)
}

/** Conservative declarative server policy; this is capability evidence, not a throughput benchmark. */
fun buildDeviceProfile(name: String, decoders: List<VideoDecoderCapability>, audio: List<String>, displayHdrTypes: Set<Int>): JsonObject {
    val selected = videoCodecs.keys.mapNotNull { mime ->
        decoders.filter { it.mime == mime && it.profiles.isNotEmpty() }
            .maxWithOrNull(compareBy<VideoDecoderCapability> { it.hardware }.thenBy { it.width.toLong() * it.height })
    }
    return buildJsonObject {
        put("Name", name)
        put("MaxStreamingBitrate", 200_000_000)
        put("MaxStaticBitrate", 200_000_000)
        putJsonArray("DirectPlayProfiles") {
            if (selected.isNotEmpty()) addJsonObject {
                put("Type", "Video")
                put("Container", "mp4,m4v,mkv,mov,webm")
                put("VideoCodec", selected.mapNotNull { videoCodecs[it.mime] }.joinToString(","))
                put("AudioCodec", audio.joinToString(","))
            }
        }
        putJsonArray("CodecProfiles") {
            for (decoder in selected) {
                val codec = videoCodecs.getValue(decoder.mime)
                val profiles = decoder.profiles.map { it.first }.toSet()
                // Dolby Vision with a compatible base layer plays as that base layer on any player
                // (profiles 8.1/8.2); without these, Jellyfin re-encodes the video to tone-map it.
                val ranges = mutableListOf("SDR", "DOVIWithSDR")
                val hdr10 = when (decoder.mime) {
                    "video/hevc" -> Levels.HEVCProfileMain10HDR10 in profiles || Levels.HEVCProfileMain10HDR10Plus in profiles
                    "video/x-vnd.on2.vp9" -> Levels.VP9Profile2HDR in profiles || Levels.VP9Profile2HDR10Plus in profiles
                    "video/av01" -> Levels.AV1ProfileMain10HDR10 in profiles || Levels.AV1ProfileMain10HDR10Plus in profiles
                    else -> false
                }
                val tenBit = when (decoder.mime) {
                    "video/avc" -> Levels.AVCProfileHigh10 in profiles
                    "video/hevc" -> Levels.HEVCProfileMain10 in profiles || hdr10
                    "video/x-vnd.on2.vp9" -> Levels.VP9Profile2 in profiles || hdr10
                    "video/av01" -> Levels.AV1ProfileMain10 in profiles || hdr10
                    else -> false
                }
                val hdr10Plus = when (decoder.mime) {
                    "video/hevc" -> Levels.HEVCProfileMain10HDR10Plus in profiles
                    "video/x-vnd.on2.vp9" -> Levels.VP9Profile2HDR10Plus in profiles
                    "video/av01" -> Levels.AV1ProfileMain10HDR10Plus in profiles
                    else -> false
                }
                // HDR10+ is HDR10 with optional dynamic metadata: an HDR10 display plays it as HDR10. Leaving it out
                // makes Jellyfin re-encode and tone-map the whole 4K video in software, which a small server can't
                // do in real time.
                if (decoder.hardware && (hdr10 || hdr10Plus) && (Display.HdrCapabilities.HDR_TYPE_HDR10 in displayHdrTypes ||
                        Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS in displayHdrTypes))
                    ranges += listOf("HDR10", "DOVIWithHDR10", "HDR10Plus", "DOVIWithHDR10Plus")
                addJsonObject {
                    put("Type", "Video"); put("Codec", codec)
                    putJsonArray("Conditions") {
                        add(condition("Width", "LessThanEqual", decoder.width.coerceAtMost(if (decoder.hardware) 3840 else 1920).toString()))
                        add(condition("Height", "LessThanEqual", decoder.height.coerceAtMost(if (decoder.hardware) 2160 else 1080).toString()))
                        add(condition("VideoBitDepth", "LessThanEqual", if (tenBit) "10" else "8", required = false))
                        // Full Dolby Vision (no compatible base) and HLG are not inferred from generic HEVC/Main10.
                        add(condition("VideoRangeType", "EqualsAny", ranges.joinToString("|"), required = false))
                    }
                }
                if (decoder.width > 1920 && decoder.maxFrameRateAtSize?.let { it.isFinite() && it > 0 } == true) {
                    // Apply the UHD pair's rate limit only to wide sources, not ordinary 1080p playback.
                    addJsonObject {
                        put("Type", "Video"); put("Codec", codec)
                        putJsonArray("Conditions") { add(condition("VideoFramerate", "LessThanEqual", decoder.maxFrameRateAtSize.toString(), required = false)) }
                        putJsonArray("ApplyConditions") { add(condition("Width", "GreaterThanEqual", "1921")) }
                    }
                }
                val knownProfiles = when (decoder.mime) {
                    "video/avc" -> listOf(
                        "baseline" to setOf(Levels.AVCProfileBaseline), "constrained baseline" to setOf(Levels.AVCProfileBaseline, Levels.AVCProfileConstrainedBaseline),
                        "main" to setOf(Levels.AVCProfileMain), "high" to setOf(Levels.AVCProfileHigh, Levels.AVCProfileConstrainedHigh),
                        "high 10" to setOf(Levels.AVCProfileHigh10))
                    "video/hevc" -> listOf("main" to setOf(Levels.HEVCProfileMain),
                        "main 10" to setOf(Levels.HEVCProfileMain10, Levels.HEVCProfileMain10HDR10, Levels.HEVCProfileMain10HDR10Plus))
                    else -> emptyList()
                }
                if (knownProfiles.isNotEmpty()) {
                    val supported = knownProfiles.mapNotNull { (profile, ids) ->
                        val level = decoder.profiles.filter { it.first in ids }.mapNotNull { wireLevel(decoder.mime, it.second) }.maxOrNull()
                        level?.let { profile to it }
                    }
                    addJsonObject {
                        put("Type", "Video"); put("Codec", codec)
                        putJsonArray("Conditions") { add(condition("VideoProfile", "EqualsAny", supported.joinToString("|") { it.first }.ifEmpty { "none" })) }
                    }
                    for ((profile, level) in supported) addJsonObject {
                        put("Type", "Video"); put("Codec", codec)
                        putJsonArray("Conditions") { add(condition("VideoLevel", "LessThanEqual", level.toString())) }
                        putJsonArray("ApplyConditions") { add(condition("VideoProfile", "Equals", profile)) }
                    }
                }
            }
        }
        putJsonArray("TranscodingProfiles") {
            // Audio-only incompatibility must not force an otherwise supported HEVC movie through H.264 encoding.
            val streamVideo = if (selected.any { it.mime == "video/hevc" }) "h264,hevc" else "h264"
            // AAC first (what a conversion produces); tracks this device decodes are copied untouched, so a
            // repackaged film keeps its own 5.1 audio instead of a stereo re-encode. MPEG-TS carries the Dolby
            // formats; fragmented MP4 also carries FLAC, Opus and ALAC. The server ranks the profiles and takes
            // the one that copies the most, as with the official client. Not DTS: on the Sony a DTS track copied
            // into fragmented MP4 played in silence (2026-12-14), so a DTS film is repackaged with another track.
            for ((container, carried) in listOf("ts" to listOf("ac3", "eac3", "mp3"),
                    "mp4" to listOf("ac3", "eac3", "mp3", "flac", "opus", "alac"))) addJsonObject {
                val copyable = listOf("aac") + carried.filter { it in audio }
                put("Type", "Video"); put("Container", container); put("Protocol", "hls")
                put("VideoCodec", streamVideo)
                put("AudioCodec", copyable.joinToString(",")); put("Context", "Streaming")
                put("MaxAudioChannels", if (copyable.size > 1) "6" else "2")
            }
        }
        putJsonArray("SubtitleProfiles") {
            for (format in listOf("srt", "vtt", "ass", "ssa")) addJsonObject { put("Format", format); put("Method", "External") }
        }
    }
}

private fun condition(property: String, comparison: String, value: String, required: Boolean = true) = buildJsonObject {
    put("Property", property); put("Condition", comparison); put("Value", value); put("IsRequired", required)
}

private fun wireLevel(mime: String, level: Int): Int? = when (mime) {
    // Android AVC levels are flags, not the server's decimal level values.
    "video/avc" -> mapOf(Levels.AVCLevel1 to 10, Levels.AVCLevel1b to 9, Levels.AVCLevel11 to 11,
        Levels.AVCLevel12 to 12, Levels.AVCLevel13 to 13, Levels.AVCLevel2 to 20, Levels.AVCLevel21 to 21,
        Levels.AVCLevel22 to 22, Levels.AVCLevel3 to 30, Levels.AVCLevel31 to 31, Levels.AVCLevel32 to 32,
        Levels.AVCLevel4 to 40, Levels.AVCLevel41 to 41, Levels.AVCLevel42 to 42,
        Levels.AVCLevel5 to 50, Levels.AVCLevel51 to 51, Levels.AVCLevel52 to 52,
        Levels.AVCLevel6 to 60, Levels.AVCLevel61 to 61, Levels.AVCLevel62 to 62)[level]
    // Each HEVC level has adjacent main/high-tier flags; map both to level_idc (30 × level).
    "video/hevc" -> listOf(30, 60, 63, 90, 93, 120, 123, 150, 153, 156, 180, 183, 186)
        .withIndex().firstOrNull { (index, _) -> level == (1 shl (index * 2)) || level == (1 shl (index * 2 + 1)) }?.value
    else -> null
}
