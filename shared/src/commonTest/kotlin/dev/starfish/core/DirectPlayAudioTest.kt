package dev.starfish.core

import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A file whose default audio this device can't decode still plays directly when another track can. */
class DirectPlayAudioTest {
    private val codecs = setOf("aac", "ac3", "eac3")
    private fun audio(index: Int, codec: String, language: String? = "eng", channels: Int = 6) =
        MediaStream(index = index, type = "Audio", codec = codec, language = language, channels = channels)

    @Test fun aDtsDefaultSwitchesToTheEac3TrackInTheSameLanguage() {
        val streams = listOf(MediaStream(index = 0, type = "Video", codec = "hevc"), audio(1, "dts"), audio(2, "eac3"))
        assertEquals(2, directPlayAudioTrack(streams, defaultIndex = 1, codecs))
    }

    @Test fun theSameLanguageWinsOverMoreChannels() {
        val streams = listOf(audio(1, "dts", "eng"), audio(2, "eac3", "hin", channels = 8), audio(3, "ac3", "eng", channels = 6))
        assertEquals(3, directPlayAudioTrack(streams, defaultIndex = 1, codecs))
    }

    @Test fun aDecodableDefaultOrNoAlternativeChangesNothing() {
        assertNull(directPlayAudioTrack(listOf(audio(1, "eac3"), audio(2, "aac")), defaultIndex = 1, codecs))
        assertNull(directPlayAudioTrack(listOf(audio(1, "dts"), audio(2, "truehd")), defaultIndex = 1, codecs))
        assertNull(directPlayAudioTrack(emptyList(), defaultIndex = null, codecs))
    }

    @Test fun theProfileListsTheCodecsItDecodes() {
        val profile = buildJsonObject {
            putJsonArray("DirectPlayProfiles") {
                addJsonObject { put("Type", "Video"); put("AudioCodec", "aac, AC3,eac3") }
            }
        }
        assertEquals(setOf("aac", "ac3", "eac3"), directPlayAudioCodecs(profile))
    }

    @Test fun aRepackagedStreamCarriesOnlyWhatItsProfilesCopy() {
        // The Odyssey: DTS-HD default (decoded here by FFmpeg when played directly) and an E-AC3 track. A
        // repackaged stream copies E-AC3; DTS would need converting, or (copied into MP4) played silent on the Sony.
        val profile = buildJsonObject {
            putJsonArray("TranscodingProfiles") {
                addJsonObject { put("Container", "ts"); put("AudioCodec", "aac,ac3,eac3") }
                addJsonObject { put("Container", "mp4"); put("AudioCodec", "aac,ac3,eac3,flac") }
            }
        }
        assertEquals(setOf("aac", "ac3", "eac3", "flac"), streamAudioCodecs(profile))
        val streams = listOf(MediaStream(index = 0, type = "Video", codec = "hevc"), audio(1, "dts"), audio(2, "eac3"))
        assertEquals(2, directPlayAudioTrack(streams, defaultIndex = 1, streamAudioCodecs(profile)))
    }
}
