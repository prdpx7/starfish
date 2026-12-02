package dev.starfish.platform

import dev.starfish.core.ClientSettings
import dev.starfish.core.Session
import dev.starfish.core.SessionPersistence

// Swift cannot implement Objective-C throwing requirements that return nullable
// objects or primitive Bool. Object results keep absence/false distinct from an
// error; these bases restore the unchanged common throwing storage contracts.
data class AppleSessionRead(val value: Session?, val error: String?)
data class AppleBooleanRead(val value: Boolean, val error: String?)

abstract class AppleSessionPersistence : SessionPersistence {
    abstract fun readResult(): AppleSessionRead

    @Throws(Exception::class)
    final override fun read(): Session? {
        val result = readResult()
        result.error?.let { throw IllegalStateException(it) }
        return result.value
    }

    @Throws(Exception::class)
    abstract override fun save(session: Session)

    @Throws(Exception::class)
    abstract override fun clear()
}

abstract class AppleClientSettings : ClientSettings {
    abstract fun autoplayResult(session: Session): AppleBooleanRead

    @Throws(Exception::class)
    final override fun autoplay(session: Session): Boolean {
        val result = autoplayResult(session)
        result.error?.let { throw IllegalStateException(it) }
        return result.value
    }

    @Throws(Exception::class)
    abstract override fun deviceId(): String

    @Throws(Exception::class)
    abstract override fun setAutoplay(session: Session, enabled: Boolean)
}
