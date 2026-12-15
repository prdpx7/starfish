package dev.starfish.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.starfish.core.SessionCodec
import dev.starfish.core.Session
import dev.starfish.core.SessionPersistence
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SessionStore(private val context: Context) : SessionPersistence {
    private val preferences by lazy {
        context.getSharedPreferences("session", Context.MODE_PRIVATE)
    }

    private fun key(create: Boolean = true): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("starfish.session", null) as? SecretKey)?.let { return it }
        check(create) { "The saved connection key is unavailable." }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                        "starfish.session",
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    override fun read(): Session? {
        val value = preferences.getString("encrypted", null) ?: return null
        return try {
            val parts = value.split(':')
            check(parts.size == 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(create = false),
                GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)),
            )
            SessionCodec.decode(
                cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).decodeToString(throwOnInvalidSequence = true)
            ).also { session ->
                context.cacheDir.resolve("library-${profileKey(session)}.json").delete()
            }
        } catch (_: Exception) {
            // A locked/unavailable key is not proof of corruption. Preserve the encrypted
            // connection and let the common startup state offer retry, never silent replacement.
            throw IllegalStateException("Starfish couldn’t read the saved connection. Retry before you change accounts.")
        }
    }

    override fun save(session: Session) {
        val encoded = SessionCodec.encode(session)
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val value =
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
                ":" +
                Base64.encodeToString(
                    cipher.doFinal(encoded.encodeToByteArray()),
                    Base64.NO_WRAP,
                )
        check(preferences.edit().putString("encrypted", value).commit()) {
            "Starfish couldn’t save the sign-in securely."
        }
    }

    override fun clear() {
        check(preferences.edit().clear().commit()) { "Starfish couldn’t remove the saved sign-in." }
    }
}
