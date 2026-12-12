package dev.starfish.core

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNamesTest {
    @Test
    fun onlyNamesUnderLocalGoToMulticastDns() {
        assertTrue(isLocalName("jellyfin.local"))
        assertTrue(isLocalName("Jellyfin.LOCAL."))
        assertFalse(isLocalName("local"))
        assertFalse(isLocalName(".local"))
        assertFalse(isLocalName("jellyfin.local.example.com"))
        assertFalse(isLocalName("192.168.1.20"))
    }

    @Test
    fun questionAsksForAnIpv4AddressAnsweredByUnicast() {
        val query = mdnsQuery("jellyfin.local")
        assertContentEquals(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0), query.copyOfRange(0, 12))
        assertContentEquals(byteArrayOf(8) + "jellyfin".encodeToByteArray() + byteArrayOf(5) + "local".encodeToByteArray() + byteArrayOf(0),
            query.copyOfRange(12, query.size - 4))
        assertContentEquals(byteArrayOf(0, 1, 0x80.toByte(), 1), query.copyOfRange(query.size - 4, query.size))
    }

    @Test
    fun readsTheAddressFromAResponseThatRepeatsTheQuestion() {
        val packet = response(question = true, answerName = pointerToQuestion, address = byteArrayOf(192.toByte(), 168.toByte(), 1, 5), ttl = 120)
        val answers = mdnsAnswers(packet, "Jellyfin.local")
        assertEquals(1, answers.size)
        assertContentEquals(byteArrayOf(192.toByte(), 168.toByte(), 1, 5), answers[0].bytes)
        assertEquals(120, answers[0].ttlSeconds)
    }

    @Test
    fun readsAnAnswerWithItsNameSpelledOut() {
        val packet = response(question = false, answerName = name("jellyfin.local"), address = byteArrayOf(10, 0, 0, 7), ttl = 4500)
        assertContentEquals(byteArrayOf(10, 0, 0, 7), mdnsAnswers(packet, "jellyfin.local").single().bytes)
    }

    @Test
    fun ignoresOtherNamesQuestionsAndBrokenPackets() {
        val other = response(question = false, answerName = name("printer.local"), address = byteArrayOf(10, 0, 0, 9), ttl = 120)
        assertTrue(mdnsAnswers(other, "jellyfin.local").isEmpty())
        // A query someone else sent is not an answer.
        assertTrue(mdnsAnswers(mdnsQuery("jellyfin.local"), "jellyfin.local").isEmpty())
        val good = response(question = true, answerName = pointerToQuestion, address = byteArrayOf(1, 2, 3, 4), ttl = 1)
        for (cut in 0 until good.size - 1) assertTrue(mdnsAnswers(good.copyOf(cut), "jellyfin.local").isEmpty())
        // A compression pointer that points at itself must not loop forever.
        val loop = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0, 0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 1, 0, 4, 1, 2, 3, 4)
        assertTrue(mdnsAnswers(loop, "jellyfin.local").isEmpty())
    }

    private val pointerToQuestion = byteArrayOf(0xC0.toByte(), 12)

    private fun name(host: String) = host.split('.').fold(byteArrayOf()) { out, label ->
        out + byteArrayOf(label.length.toByte()) + label.encodeToByteArray()
    } + byteArrayOf(0)

    private fun response(question: Boolean, answerName: ByteArray, address: ByteArray, ttl: Int): ByteArray {
        val header = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, if (question) 1 else 0, 0, 1, 0, 0, 0, 0)
        val asked = if (question) name("jellyfin.local") + byteArrayOf(0, 1, 0, 1) else byteArrayOf()
        val record = answerName + byteArrayOf(0, 1, 0x80.toByte(), 1,
            (ttl ushr 24).toByte(), (ttl ushr 16).toByte(), (ttl ushr 8).toByte(), ttl.toByte(), 0, 4) + address
        return header + asked + record
    }
}
