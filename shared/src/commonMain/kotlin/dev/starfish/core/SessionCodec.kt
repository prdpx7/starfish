package dev.starfish.core

import kotlinx.serialization.encodeToString

/** Platform secure stores persist this only as a protected secret, never as metadata. */
object SessionCodec {
    const val maxEncodedBytes = 65_536

    @Throws(Exception::class)
    fun encode(session: Session): String = StarfishJson.encodeToString(session).also {
        require(it.encodeToByteArray().size <= maxEncodedBytes) { "Session exceeds the secure storage limit." }
    }

    @Throws(Exception::class)
    fun decode(encoded: String): Session {
        require(encoded.encodeToByteArray().size <= maxEncodedBytes) { "Session exceeds the secure storage limit." }
        return StarfishJson.decodeFromString<Session>(encoded)
    }
}
