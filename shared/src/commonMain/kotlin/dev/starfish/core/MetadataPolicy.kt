package dev.starfish.core

import org.kotlincrypto.hash.sha2.SHA256

/** Identical cache bounds and non-secret profile keys on every platform. */
object MetadataPolicy {
    const val maxEntries = 64
    const val maxBytes = 2 * 1024 * 1024
    const val maxEntryBytes = 256 * 1024
    const val maxAgeMillis = 24 * 60 * 60 * 1000L

    fun profileKey(session: Session): String = digest(session.server + ":" + session.userId)

    fun scope(session: Session): String = digest(listOf(
        session.server, session.userId, session.seerrUrl.orEmpty(),
        session.seerrUserId?.toString().orEmpty(), session.radarr?.url.orEmpty(),
        session.prowlarr?.url.orEmpty(), session.downloader?.url.orEmpty(),
        session.downloader?.username.orEmpty(),
    ).joinToString("\n"))

    private fun digest(value: String) = SHA256().digest(value.encodeToByteArray())
        .joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
}

/** Nullable Swift boundary: rejected media URLs must not throw an undeclared Kotlin exception. */
object MediaAccess {
    fun url(server: String, candidate: String): String? =
        runCatching { jellyfinStreamUrl(server, candidate) }.getOrNull()
}
