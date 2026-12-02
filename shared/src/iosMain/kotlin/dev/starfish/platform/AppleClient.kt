package dev.starfish.platform

import dev.starfish.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlinx.serialization.json.*
import platform.Foundation.*

/** Apple supplies Keychain/SQLite adapters. This is not an Android runtime translated for iOS. */
class AppleClient(metadata: MetadataStorage, sessions: SessionPersistence, settings: ClientSettings) {
    private val client = HttpClient(Darwin) {
        engine {
            configureSession {
                URLCache = null
                URLCredentialStorage = null
                HTTPCookieStorage = null
                HTTPShouldSetCookies = false
                requestCachePolicy = NSURLRequestReloadIgnoringLocalCacheData
            }
        }
        starfishDefaults()
    }
    val runtime = ClientRuntime(client, metadata, sessions, settings, object : ClientClock {
        override fun epochMillis() = (NSDate().timeIntervalSince1970 * 1_000).toLong()
        override fun elapsedMillis() = (NSProcessInfo.processInfo.systemUptime * 1_000).toLong()
    }, appleProfile(), "iOS")

    fun close() { client.close() }
}

/** Conservative initial AVFoundation profile; no HDR/HEVC or arbitrary transcode promise. */
private fun appleProfile() = buildJsonObject {
    put("Name", "Starfish iOS")
    put("MaxStreamingBitrate", 20_000_000)
    put("MaxStaticBitrate", 20_000_000)
    putJsonArray("DirectPlayProfiles") {
        addJsonObject {
            put("Type", "Video"); put("Container", "mp4,m4v,mov")
            put("VideoCodec", "h264"); put("AudioCodec", "aac,mp3")
        }
    }
    putJsonArray("CodecProfiles") {
        addJsonObject {
            put("Type", "Video"); put("Codec", "h264")
            putJsonArray("Conditions") {
                for ((property, value) in listOf("Width" to "1920", "Height" to "1080")) addJsonObject {
                    put("Condition", "LessThanEqual"); put("Property", property)
                    put("Value", value); put("IsRequired", true)
                }
            }
        }
    }
    putJsonArray("TranscodingProfiles") {
        addJsonObject {
            put("Type", "Video"); put("Container", "ts"); put("Protocol", "hls")
            put("VideoCodec", "h264"); put("AudioCodec", "aac")
            put("Context", "Streaming"); put("MaxAudioChannels", "2")
        }
    }
    putJsonArray("SubtitleProfiles") {
        addJsonObject { put("Format", "vtt"); put("Method", "Hls") }
    }
}
