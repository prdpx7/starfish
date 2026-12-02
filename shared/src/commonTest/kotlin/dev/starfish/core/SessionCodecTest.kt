package dev.starfish.core

import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SessionCodecTest {
    private val session = Session("https://fixture.invalid", "", "viewer", "Sample viewer", "device")

    @Test fun byteBudgetIncludesTheWholeSerializedSessionAndAcceptsTheExactBoundary() {
        val overhead = SessionCodec.encode(session).encodeToByteArray().size
        val exact = session.copy(token = "a".repeat(SessionCodec.maxEncodedBytes - overhead))
        val encoded = SessionCodec.encode(exact)
        assertEquals(SessionCodec.maxEncodedBytes, encoded.encodeToByteArray().size)
        assertEquals(exact, SessionCodec.decode(encoded))
        val overflow = exact.copy(token = exact.token + "a")
        assertFailsWith<IllegalArgumentException> { SessionCodec.encode(overflow) }
        assertFailsWith<IllegalArgumentException> { SessionCodec.decode(StarfishJson.encodeToString(overflow)) }
    }

    @Test fun multibyteCredentialsAreBoundedByUtf8BytesRatherThanCharacterCount() {
        val large = session.copy(token = "é".repeat(SessionCodec.maxEncodedBytes / 2))
        val encoded = StarfishJson.encodeToString(large)
        assertTrue(encoded.length < SessionCodec.maxEncodedBytes)
        assertTrue(encoded.encodeToByteArray().size > SessionCodec.maxEncodedBytes)
        assertFailsWith<IllegalArgumentException> { SessionCodec.encode(large) }
        assertFailsWith<IllegalArgumentException> { SessionCodec.decode(encoded) }
    }
}
