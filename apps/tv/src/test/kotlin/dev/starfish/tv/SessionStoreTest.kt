package dev.starfish.tv

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import dev.starfish.platform.SessionStore
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SessionStoreTest {
    private lateinit var context: Context
    private lateinit var preferences: SharedPreferences

    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        preferences = context.getSharedPreferences("isolated-session-test", Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
    }

    private fun store(values: SharedPreferences = preferences) = SessionStore(object : ContextWrapper(context) {
        override fun getSharedPreferences(name: String, mode: Int) = values
    })

    @Test fun missingConnectionIsNotAStorageFailure() {
        assertNull(store().read())
        assertTrue(preferences.all.isEmpty())
    }

    @Test fun unreadableConnectionIsPreservedAndDoesNotBecomeAnEmptySession() {
        // Invalid ciphertext cannot decrypt even if a Keystore provider happens to be present.
        val encoded = "AQ==:Ag=="
        preferences.edit().putString("encrypted", encoded).commit()
        val failure = assertThrows(IllegalStateException::class.java) { store().read() }
        assertEquals(encoded, preferences.getString("encrypted", null))
        assertTrue(failure.message.orEmpty().contains("Retry before you change accounts"))
        assertFalse(failure.message.orEmpty().contains(encoded))
    }

    @Test fun malformedConnectionAlsoRemainsAvailableForExplicitRecovery() {
        preferences.edit().putString("encrypted", "malformed-encrypted-value").commit()
        assertThrows(IllegalStateException::class.java) { store().read() }
        assertEquals("malformed-encrypted-value", preferences.getString("encrypted", null))
    }

    @Test fun failedDeletionDoesNotClaimSuccessOrRemoveSavedBytes() {
        preferences.edit().putString("encrypted", "saved-encrypted-bytes").commit()
        val failing = object : SharedPreferences by preferences {
            override fun edit() = object : SharedPreferences.Editor by preferences.edit() {
                override fun clear(): SharedPreferences.Editor = this
                override fun commit() = false
            }
        }
        assertThrows(IllegalStateException::class.java) { store(failing).clear() }
        assertEquals("saved-encrypted-bytes", preferences.getString("encrypted", null))
    }
}
