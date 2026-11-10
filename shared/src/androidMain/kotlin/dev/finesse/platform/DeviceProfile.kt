package dev.finesse.platform

import android.media.MediaCodecList
import kotlinx.serialization.json.*

fun deviceProfile(name: String = "Finesse Android"): JsonObject {
    val decoders =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
    val video =
        linkedMapOf(
            "video/avc" to "h264",
            "video/hevc" to "hevc",
            "video/x-vnd.on2.vp9" to "vp9",
            "video/av01" to "av1",
        )
    val supportedVideo =
        video.filterKeys { mime ->
            decoders.any { d -> d.supportedTypes.any { it.equals(mime, true) } }
        }
    val audio =
        linkedMapOf(
                "audio/mp4a-latm" to "aac",
                "audio/mpeg" to "mp3",
                "audio/flac" to "flac",
                "audio/opus" to "opus",
                "audio/vorbis" to "vorbis",
                "audio/ac3" to "ac3",
                "audio/eac3" to "eac3",
            )
            .filterKeys { mime ->
                decoders.any { d -> d.supportedTypes.any { it.equals(mime, true) } }
            }
    return buildJsonObject {
        put("Name", name)
        put("MaxStreamingBitrate", 200_000_000)
        put("MaxStaticBitrate", 200_000_000)
        putJsonArray("DirectPlayProfiles") {
            addJsonObject {
                put("Type", "Video")
                put("Container", "mp4,m4v,mkv,mov,webm")
                put("VideoCodec", supportedVideo.values.joinToString(","))
                put("AudioCodec", audio.values.joinToString(","))
            }
        }
        putJsonArray("CodecProfiles") {
            for ((mime, codec) in supportedVideo) {
                val limits =
                    decoders
                        .filter { d -> d.supportedTypes.any { it.equals(mime, true) } }
                        .mapNotNull { decoder ->
                            runCatching { decoder.getCapabilitiesForType(mime).videoCapabilities }
                                .getOrNull()
                        }
                val width =
                    limits.maxOfOrNull { it.supportedWidths.upper }?.coerceAtMost(3840) ?: 1920
                val height =
                    limits.maxOfOrNull { it.supportedHeights.upper }?.coerceAtMost(2160) ?: 1080
                addJsonObject {
                    put("Type", "Video")
                    put("Codec", codec)
                    putJsonArray("Conditions") {
                        addJsonObject {
                            put("Condition", "LessThanEqual")
                            put("Property", "Width")
                            put("Value", width.toString())
                            put("IsRequired", true)
                        }
                        addJsonObject {
                            put("Condition", "LessThanEqual")
                            put("Property", "Height")
                            put("Value", height.toString())
                            put("IsRequired", true)
                        }
                    }
                }
            }
        }
        putJsonArray("TranscodingProfiles") {
            addJsonObject {
                put("Type", "Video")
                put("Container", "ts")
                put("Protocol", "hls")
                put("VideoCodec", "h264")
                put("AudioCodec", "aac")
                put("Context", "Streaming")
                put("MaxAudioChannels", "2")
            }
        }
        putJsonArray("SubtitleProfiles") {
            for (format in listOf("srt", "vtt", "ass", "ssa")) addJsonObject {
                put("Format", format)
                put("Method", "External")
            }
        }
    }
}
