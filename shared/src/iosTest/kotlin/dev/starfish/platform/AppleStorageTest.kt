package dev.starfish.platform

import dev.starfish.core.Session
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AppleStorageTest {
    private val session = Session("https://fixture.invalid", "fixture", "viewer", "Fixture viewer", "device")

    @Test
    fun sessionAbsenceAndFailureStayDistinctAtTheCommonBoundary() {
        var result = AppleSessionRead(null, null)
        val storage = object : AppleSessionPersistence() {
            override fun readResult() = result
            override fun save(session: Session) { result = AppleSessionRead(session, null) }
            override fun clear() { result = AppleSessionRead(null, null) }
        }
        assertNull(storage.read())
        storage.save(session)
        assertSame(session, storage.read())
        result = AppleSessionRead(session, "Protected connection unavailable")
        assertEquals("Protected connection unavailable", assertFailsWith<IllegalStateException> { storage.read() }.message)
        storage.clear()
        assertNull(storage.read())
    }

    @Test
    fun autoplayOffAndFailureStayDistinctAtTheCommonBoundary() {
        var result = AppleBooleanRead(false, null)
        val settings = object : AppleClientSettings() {
            override fun autoplayResult(session: Session) = result
            override fun deviceId() = "device"
            override fun setAutoplay(session: Session, enabled: Boolean) { result = AppleBooleanRead(enabled, null) }
        }
        assertFalse(settings.autoplay(session))
        settings.setAutoplay(session, true)
        assertTrue(settings.autoplay(session))
        result = AppleBooleanRead(false, "Protected autoplay unavailable")
        assertEquals("Protected autoplay unavailable", assertFailsWith<IllegalStateException> { settings.autoplay(session) }.message)
        settings.setAutoplay(session, false)
        assertFalse(settings.autoplay(session))
    }
}
