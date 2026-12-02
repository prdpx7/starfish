package dev.starfish.tv

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import dev.starfish.core.*
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicitly authorised Sony-only diagnostic; default fixture runs never read a viewer session. */
@RunWith(AndroidJUnit4::class)
class LiveServiceReadOnlyTest {
    @Test fun emulatorSavedSessionCanSearchRealPi() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveEmulatorReadOnly") == "yes")
        check(Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("sdk"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StarfishApplication
        val session = checkNotNull(app.sessions.read())
        var stage = "library search"
        try {
            val local = app.jellyfin.search(session, "Ramayana")
            stage = "Seerr search"
            val catalog = app.seerr.discover(session, "Ramayana")
            assertTrue("Catalog target absent", catalog.items.any { it.id == 84092 })
            stage = "availability"
            val detail = app.seerr.detail(session, catalog.items.first { it.id == 84092 })
            assertTrue(app.availability.check(session, detail).confirmed)
        } catch (error: Exception) {
            val causes = generateSequence(error as Throwable?) { it.cause }.take(4).map { it.javaClass.simpleName }.toList()
            fail("Emulator saved-session $stage: $causes")
        }
    }
    /** Local AVD, real Pi APIs. Session is short-lived and never written to the APK, disk or app store. */
    @Test fun emulatorCanInspectRealCatalogThroughModel() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveEmulatorReadOnly") == "yes")
        check(Build.FINGERPRINT.contains("generic") || Build.FINGERPRINT.contains("sdk"))
        val port = checkNotNull(args.getString("bridgePort")).toInt()
        val nonce = checkNotNull(args.getString("bridgeNonce"))
        val connection = URL("http://127.0.0.1:$port/session").openConnection() as HttpURLConnection
        connection.setRequestProperty("X-Emulator-Test-Nonce", nonce)
        connection.connectTimeout = 3000; connection.readTimeout = 3000
        val credentials = try { StarfishJson.parseToJsonElement(connection.inputStream.bufferedReader().use { it.readText() }).jsonObject }
            finally { connection.disconnect() }
        fun field(name: String) = checkNotNull(credentials[name]?.jsonPrimitive?.content)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StarfishApplication
        var session: Session? = null
        var stage = "login"
        try {
            session = app.jellyfin.login(field("JELLYFIN_URL"), field("JELLYFIN_USERNAME"), field("JELLYFIN_PASSWORD"), "starfish-avd-live-catalog")
            stage = "Seerr login"
            session = app.seerr.login(checkNotNull(session), field("SEERR_URL"), field("JELLYFIN_USERNAME"), field("JELLYFIN_PASSWORD"))
            val title = CatalogTitle(84092, "Ramayana: The Legend of Prince Rama", "movie")
            stage = "Seerr title"
            val detail = app.seerr.detail(checkNotNull(session), title)
            stage = "Jellyfin availability"
            val availability = app.availability.check(checkNotNull(session), detail)
            assertTrue("Expected absent library item", availability.confirmed && availability.match == null)
            stage = "Seerr profile"
            assertTrue("Dual-language profile absent", app.seerr.movieRequestProfiles(checkNotNull(session)).any { it.profileId == 8 })
            stage = "actual LibraryModel.selectCatalog"
            val store = object : SessionPersistence {
                override fun read(): Session = checkNotNull(session)
                override fun save(session: Session) { error("Read-only test must not save a session") }
                override fun clear() { error("Read-only test must not clear a session") }
            }
            val model = LibraryModel(app.runtime, store)
            repeat(100) { if (!model.state.value.booting && model.state.value.session != null) return@repeat; delay(50) }
            check(model.state.value.session != null) { "Model did not restore the temporary session" }
            model.selectCatalog(title)
            repeat(100) {
                val status = model.state.value.catalogTitle?.availability
                if (status != "checking" && status != null) return@repeat
                delay(50)
            }
            val state = model.state.value
            assertTrue("Model result: ${state.catalogTitle?.availability}; error present: ${state.error != null}",
                state.catalogTitle?.availability == "requestable")
            if (args.getString("prepareEmulatorApp") == "yes") {
                check(app.sessions.read() == null) { "Emulator already has a saved session; refusing to overwrite it." }
                app.sessions.save(checkNotNull(session))
            }
        } catch (error: Exception) {
            val causes = generateSequence(error as Throwable?) { it.cause }.take(4).map { it.javaClass.simpleName }.toList()
            fail("Emulator live $stage: $causes")
        } finally {
            if (args.getString("prepareEmulatorApp") != "yes")
                session?.let { runCatching { app.seerr.logout(it) }; runCatching { app.jellyfin.logout(it) } }
        }
    }

    @Test fun currentViewerCanInspectRamayanaRequestability() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSonyReadOnly") == "yes")
        check(Build.MANUFACTURER == "Sony" && Build.MODEL == "BRAVIA 4K VH22")
        val app = instrumentation.targetContext.applicationContext as StarfishApplication
        val session = checkNotNull(app.sessions.read())
        check(session.server == "http://192.168.1.20:8096" && session.seerrUrl == "http://192.168.1.20:5055")
        var step = "catalog detail"
        try {
            val detail = app.seerr.detail(session, dev.starfish.core.CatalogTitle(84092, "Ramayana", "movie"))
            step = "library availability"
            val check = app.availability.check(session, detail)
            assertTrue("Library absence must be confirmed", check.confirmed && check.match == null)
            step = "acquisition profiles"
            assertTrue(app.seerr.movieRequestProfiles(session).any { it.profileId == 8 })
        } catch (error: Exception) {
            val path = Regex("at path: ([^\\s]+)").find(error.message.orEmpty())?.groupValues?.get(1)
            fail("Read-only $step failed: ${error.javaClass.simpleName}; JSON path=$path")
        }
    }

    @Test fun currentViewerCanReadRealSeerrRequests() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSonyReadOnly") == "yes")
        check(Build.MANUFACTURER == "Sony" && Build.MODEL == "BRAVIA 4K VH22")
        val app = instrumentation.targetContext.applicationContext as StarfishApplication
        val session = checkNotNull(app.sessions.read()) { "Sign into Starfish before this opt-in check." }
        check(session.server == "http://192.168.1.20:8096" && session.seerrUrl == "http://192.168.1.20:5055")
        assertTrue("The current profile must have its own Seerr connection", session.seerrConnected)
        try {
            val page = app.seerr.requests(session)
            assertTrue("The live request page must respect the client bound", page.items.size <= 20)
        } catch (error: Exception) {
            // Do not print exception bodies: HTTP/JSON failures can contain private response data.
            val path = Regex("at path: ([^\\s]+)").find(error.message.orEmpty())?.groupValues?.get(1)
            val frames = error.stackTrace.filter { it.fileName == "Seerr.kt" }.take(3).joinToString { it.toString() }
            fail("Live Seerr read failed: ${error.javaClass.simpleName}; JSON path=$path; frames=$frames")
        }
    }
}
