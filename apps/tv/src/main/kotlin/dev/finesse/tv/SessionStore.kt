package dev.finesse.tv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dev.finesse.core.FinesseJson
import dev.finesse.core.Session
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.encodeToString

interface SessionPersistence {
    fun read(): Session?
    fun save(session: Session)
    fun clear()
}

class SessionStore(private val context: Context) : SessionPersistence {
    private val preferences by lazy {
        context.getSharedPreferences("session", Context.MODE_PRIVATE)
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("finesse.session", null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            "finesse.session",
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
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                key(),
                GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)),
            )
            FinesseJson.decodeFromString<Session>(
                cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)).decodeToString()
            )
        } catch (_: Exception) {
            clear()
            null
        }
    }

    override fun save(session: Session) {
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val value =
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
                ":" +
                Base64.encodeToString(
                    cipher.doFinal(FinesseJson.encodeToString(session).encodeToByteArray()),
                    Base64.NO_WRAP,
                )
        check(preferences.edit().putString("encrypted", value).commit()) {
            "Unable to save the session securely."
        }
    }

    override fun clear() {
        preferences.edit().clear().commit()
    }
}
