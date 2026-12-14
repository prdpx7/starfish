package dev.starfish.tv

import android.media.MediaCodecInfo.CodecProfileLevel as L
import android.view.Display
import dev.starfish.platform.VideoDecoderCapability
import dev.starfish.platform.buildDeviceProfile
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DeviceProfileTest {
    private val hevc = VideoDecoderCapability("video/hevc", true, 3840, 2160,
        listOf(L.HEVCProfileMain to L.HEVCMainTierLevel51, L.HEVCProfileMain10 to L.HEVCHighTierLevel51), 30.0)
    private fun profile(vararg decoders: VideoDecoderCapability, hdr: Set<Int> = emptySet()) =
        buildDeviceProfile("Fixture", decoders.toList(), listOf("aac"), hdr)
    private fun rules(profile: JsonObject) = profile["CodecProfiles"]!!.jsonArray.map { it.jsonObject }
    private fun conditions(rule: JsonObject) = rule["Conditions"]!!.jsonArray.map { it.jsonObject }
    private fun values(profile: JsonObject, property: String) = rules(profile).flatMap(::conditions)
        .filter { it["Property"]!!.jsonPrimitive.content == property }.map { it["Value"]!!.jsonPrimitive.content }

    @Test fun main10AndLevelComeFromActualProfilePairsNotMimePresence() {
        val p = profile(hevc)
        assertEquals(listOf("main|main 10"), values(p, "VideoProfile"))
        assertEquals(listOf("153", "153"), values(p, "VideoLevel"))
        val mainOnly = profile(hevc.copy(profiles = listOf(L.HEVCProfileMain to L.HEVCMainTierLevel4)))
        assertEquals(listOf("main"), values(mainOnly, "VideoProfile"))
        assertEquals(listOf("8"), values(mainOnly, "VideoBitDepth"))
        assertEquals(listOf("120"), values(mainOnly, "VideoLevel"))
    }
    @Test fun softwareCodecDoesNotAdvertiseUhdEvenWithLargeReportedDimensions() {
        val p = profile(hevc.copy(hardware = false))
        assertEquals(listOf("1920"), values(p, "Width"))
        assertEquals(listOf("1080"), values(p, "Height"))
    }
    @Test fun capabilitiesAreNeverCombinedAcrossDifferentDecoders() {
        val hardware1080 = hevc.copy(width = 1920, height = 1080, profiles = listOf(L.HEVCProfileMain to L.HEVCMainTierLevel4))
        val p = profile(hardware1080, hevc.copy(hardware = false))
        assertEquals(listOf("1920"), values(p, "Width"))
        assertEquals(listOf("main"), values(p, "VideoProfile"))
        assertEquals(listOf("120"), values(p, "VideoLevel"))
    }
    @Test fun hdrNeedsBothDecoderFormatAndDisplaySupportAndDoesNotInventDolbyVision() {
        val decoder = hevc.copy(profiles = listOf(L.HEVCProfileMain10HDR10 to L.HEVCMainTierLevel51))
        val hdr = setOf(Display.HdrCapabilities.HDR_TYPE_HDR10, Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION)
        assertEquals(listOf("SDR|DOVIWithSDR"), values(profile(decoder), "VideoRangeType"))
        assertEquals(listOf("SDR|DOVIWithSDR"), values(profile(hevc, hdr = hdr), "VideoRangeType"))
        // DV 8.1 carries an HDR10 base layer: playable wherever HDR10 is, never re-encoded on the server.
        // HDR10+ (and DV 8.1 over HDR10+) plays as HDR10 on an HDR10-only display, such as a Sony BRAVIA.
        assertEquals(listOf("SDR|DOVIWithSDR|HDR10|DOVIWithHDR10|HDR10Plus|DOVIWithHDR10Plus"),
            values(profile(decoder, hdr = hdr), "VideoRangeType"))
        assertEquals(listOf("SDR|DOVIWithSDR"), values(profile(decoder.copy(hardware = false), hdr = hdr), "VideoRangeType"))
    }
    @Test fun uhdFrameRateRestrictionDoesNotRestrictLowerResolutionStreams() {
        val rule = rules(profile(hevc)).single { conditions(it).any { c -> c["Property"]!!.jsonPrimitive.content == "VideoFramerate" } }
        assertEquals("30.0", conditions(rule).single()["Value"]!!.jsonPrimitive.content)
        val apply = rule["ApplyConditions"]!!.jsonArray.single().jsonObject
        assertEquals("Width", apply["Property"]!!.jsonPrimitive.content)
        assertEquals("GreaterThanEqual", apply["Condition"]!!.jsonPrimitive.content)
        val threshold = apply["Value"]!!.jsonPrimitive.int
        assertFalse(1920 >= threshold)
        assertTrue(1921 >= threshold)
        assertTrue(3840 >= threshold)
        // Jellyfin 10.11.9 ProfileConditionType has no strict GreaterThan enum member.
        val wireComparisons = setOf("Equals", "NotEquals", "LessThanEqual", "GreaterThanEqual", "EqualsAny")
        rules(profile(hevc)).forEach { r ->
            (conditions(r) + r["ApplyConditions"]?.jsonArray.orEmpty().map { it.jsonObject }).forEach { c ->
                assertTrue(c.toString(), c["Condition"]!!.jsonPrimitive.content in wireComparisons)
            }
        }
    }
    @Test fun supportedHevcRemainsAvailableForAudioOnlyConversion() {
        fun codecs(p: JsonObject) = p["TranscodingProfiles"]!!.jsonArray.map { it.jsonObject["VideoCodec"]!!.jsonPrimitive.content.split(",") }.distinct().single()
        assertTrue("hevc" in codecs(profile(hevc)))
        assertEquals(listOf("h264"), codecs(profile()))
    }
    @Test fun repackagingCopiesEveryAudioFormatThisDeviceDecodes() {
        fun audio(p: JsonObject) = p["TranscodingProfiles"]!!.jsonArray.associate {
            it.jsonObject["Container"]!!.jsonPrimitive.content to it.jsonObject["AudioCodec"]!!.jsonPrimitive.content.split(",") }
        // FLAC rides in fragmented MP4. DTS is never copied into a stream: on the Sony it played in silence.
        val withDts = audio(buildDeviceProfile("Fixture", listOf(hevc), listOf("aac", "ac3", "eac3", "dts", "flac"), emptySet()))
        assertEquals(listOf("aac", "ac3", "eac3"), withDts["ts"])
        assertEquals(listOf("aac", "ac3", "eac3", "flac"), withDts["mp4"])
        // Never offered for copying when this device cannot decode it.
        assertEquals(listOf("aac"), audio(profile(hevc))["mp4"])
    }
    @Test fun missingCapabilitiesDoNotAdvertiseAUniversalDirectPlayProfile() {
        assertTrue(profile()["DirectPlayProfiles"]!!.jsonArray.isEmpty())
        assertTrue(profile(hevc.copy(profiles = emptyList()))["DirectPlayProfiles"]!!.jsonArray.isEmpty())
    }
    @Test fun videoBitDepthIsBoundedForAv1AndVp9Too() {
        val av1 = hevc.copy(mime = "video/av01", profiles = listOf(L.AV1ProfileMain8 to L.AV1Level51))
        assertEquals(listOf("8"), values(profile(av1), "VideoBitDepth"))
        val vp9 = hevc.copy(mime = "video/x-vnd.on2.vp9", profiles = listOf(L.VP9Profile2 to L.VP9Level51))
        assertEquals(listOf("10"), values(profile(vp9), "VideoBitDepth"))
    }
}
