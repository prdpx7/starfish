package dev.starfish.platform

import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.StarfishJson
import dev.starfish.core.Session
import dev.starfish.core.SessionCodec
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Self-instrumenting library APK, never a TV/phone viewer's UID or storage. */
@RunWith(AndroidJUnit4::class)
class SessionStoreIntegrationTest {
    private lateinit var context: Context
    private lateinit var preferences: SharedPreferences
    private lateinit var keys: KeyStore
    private var isolated = false
    private val alias = "starfish.session"
    private val sample = Session("https://fixture.invalid", "fixture-token", "fixture-viewer", "Fixture viewer", "fixture-device")

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        // Check BEFORE touching preferences or Keystore. A separate APK name is
        // insufficient if instrumentation were accidentally targeting a viewer.
        check(context.packageName == "dev.starfish.core.test")
        check(context.applicationInfo.uid == Process.myUid())
        check(context.packageManager.getPackagesForUid(Process.myUid())?.toSet() == setOf("dev.starfish.core.test"))
        preferences = context.getSharedPreferences("session", Context.MODE_PRIVATE)
        check(preferences.edit().clear().commit())
        keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        isolated = true
        keys.deleteEntry(alias)
    }

    @After fun cleanUp() {
        if (!isolated) return
        keys.deleteEntry(alias)
        check(context.deleteSharedPreferences("session"))
    }

    private fun envelope() = requireNotNull(preferences.getString("encrypted", null))

    private fun putEnvelope(value: String) {
        check(preferences.edit().putString("encrypted", value).commit())
    }

    private fun unreadable(value: String) {
        val failure = assertThrows(IllegalStateException::class.java) { SessionStore(context).read() }
        assertEquals(value, envelope())
        assertTrue(failure.message.orEmpty().contains("Retry before you change accounts"))
        assertNull(failure.cause)
        assertFalse(failure.message.orEmpty().contains(sample.token))
        assertFalse(failure.message.orEmpty().contains(value))
    }

    /** Reproduce the pre-codec AES/GCM format with this APK's real Keystore key. */
    private fun legacyEnvelope(bytes: ByteArray): String {
        val key = keys.getKey(alias, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(cipher.doFinal(bytes), Base64.NO_WRAP)
    }

    @Test fun encryptedSessionSurvivesAdapterRecreationWithANonexportableKey() {
        val first = SessionStore(context)
        assertNull(first.read())
        assertFalse(keys.containsAlias(alias))
        first.save(sample)
        val original = envelope()
        assertFalse(original.contains(sample.token))
        assertFalse(original.contains(sample.server))
        val key = keys.getKey(alias, null) as SecretKey
        assertEquals("AES", key.algorithm)
        assertNull(key.encoded)
        assertEquals(sample, SessionStore(context).read())
        first.save(sample)
        assertNotEquals(original, envelope()) // fresh GCM IV, not deterministic encryption
        assertEquals(sample, SessionStore(context).read())
        first.clear()
        assertNull(SessionStore(context).read())
        assertTrue(preferences.all.isEmpty())
    }

    @Test fun missingKeyPreservesCiphertextAndNeverCreatesAReplacementOnRead() {
        SessionStore(context).save(sample)
        val original = envelope()
        keys.deleteEntry(alias) // ONLY this isolated test UID's key, never a viewer key
        assertFalse(keys.containsAlias(alias))
        unreadable(original)
        assertFalse(keys.containsAlias(alias))
    }

    @Test fun authenticatedCiphertextDamageIsPreservedWithoutRotatingTheKey() {
        SessionStore(context).save(sample)
        val parts = envelope().split(':')
        val bytes = Base64.decode(parts[1], Base64.NO_WRAP)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        val damaged = parts[0] + ":" + Base64.encodeToString(bytes, Base64.NO_WRAP)
        putEnvelope(damaged)
        unreadable(damaged)
        assertTrue(keys.containsAlias(alias))
    }

    @Test fun sizePolicyRejectsBeforeCreatingAKeyOrWritingAnything() {
        val tooLarge = sample.copy(token = "x".repeat(SessionCodec.maxEncodedBytes))
        assertThrows(IllegalArgumentException::class.java) { SessionStore(context).save(tooLarge) }
        assertFalse(keys.containsAlias(alias))
        assertTrue(preferences.all.isEmpty())
    }

    @Test fun rejectedOversizeReplacementKeepsThePreviousEncryptedConnection() {
        val store = SessionStore(context)
        store.save(sample)
        val original = envelope()
        val tooLarge = sample.copy(token = "é".repeat(SessionCodec.maxEncodedBytes / 2))
        assertThrows(IllegalArgumentException::class.java) { store.save(tooLarge) }
        assertEquals(original, envelope())
        assertEquals(sample, SessionStore(context).read())
    }

    @Test fun oversizedLegacyPlaintextStaysProtectedAndRequiresExplicitRemoval() {
        val store = SessionStore(context)
        store.save(sample)
        val json = StarfishJson.encodeToString(sample.copy(token = "x".repeat(SessionCodec.maxEncodedBytes)))
        val original = legacyEnvelope(json.encodeToByteArray())
        putEnvelope(original)
        unreadable(original)
        store.clear()
        assertNull(SessionStore(context).read())
    }

    @Test fun invalidUtf8PlaintextIsNotSilentlyReplacedInsideTheSavedToken() {
        SessionStore(context).save(sample)
        val bytes = SessionCodec.encode(sample).encodeToByteArray()
        val tokenStart = bytes.toList().windowed(sample.token.length).indexOfFirst {
            it == sample.token.encodeToByteArray().toList()
        }
        check(tokenStart >= 0)
        bytes[tokenStart] = 0xff.toByte()
        val original = legacyEnvelope(bytes)
        putEnvelope(original)
        unreadable(original)
    }
}
