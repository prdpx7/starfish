package dev.starfish.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.connectStarfish
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit ADB provisioning only; no receiver/deep-link or enrollment secret ships in the app. */
@RunWith(AndroidJUnit4::class)
class InstallProxySessionTest {
    @Test fun installVerifiedEncryptedConnectionWithoutOpeningAnActivity() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("installPrivateConnection") == "true")
        val connection = args.getString("connectionUrl")
        assumeTrue(connection != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName in setOf("dev.starfish.tv", "dev.starfish.tv.benchmark"))
        val app = context.applicationContext as StarfishApplication
        val store = SessionStore(context)
        val preferences = context.getSharedPreferences("device", 0)
        val deviceId = store.read()?.deviceId ?: preferences.getString("id", null)
            ?: UUID.randomUUID().toString().also { preferences.edit().putString("id", it).commit() }
        try {
            val session = connectStarfish(app.client, connection!!, deviceId)
            store.save(session)
            assertTrue("Encrypted session verification failed", store.read() == session)
            val encrypted = context.getSharedPreferences("session", 0).getString("encrypted", "").orEmpty()
            assertTrue("Credentials must be encrypted", encrypted.isNotBlank() && !encrypted.contains(session.token) && !encrypted.contains(connection))
            assertTrue("Proxy identity missing", session.proxyOrigin != null && session.seerrConnected)
        } finally {
            app.client.close()
        }
    }
}
