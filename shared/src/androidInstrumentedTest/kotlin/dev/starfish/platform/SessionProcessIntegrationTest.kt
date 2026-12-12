package dev.starfish.platform

import android.content.Context
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Staged by the PC driver. Two checkpoints MUST be killed, never reported as passing tests. */
@RunWith(AndroidJUnit4::class)
class SessionProcessIntegrationTest {
    private lateinit var context: Context
    private lateinit var run: String
    private val control by lazy { context.getSharedPreferences("session-process-fixture", Context.MODE_PRIVATE) }
    private val encrypted by lazy { context.getSharedPreferences("session", Context.MODE_PRIVATE) }
    private val keys by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }
    private val alias = "starfish.session"

    @Before fun isolate() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        // UID, not just the Context/package name, determines Keystore ownership.
        check(context.packageName == "dev.starfish.core.test")
        check(context.applicationInfo.uid == Process.myUid())
        check(context.packageManager.getPackagesForUid(Process.myUid())?.toSet() == setOf("dev.starfish.core.test"))
        val argument = InstrumentationRegistry.getArguments().getString("fixtureRun")
        assumeNotNull(argument) // Ordinary connected tests must not enter a host-controlled death checkpoint.
        run = UUID.fromString(argument).toString()
    }

    private fun sample() = Session(
        "https://fixture.invalid/starfish", "fixture-token-$run", "fixture-viewer", "Fixture viewer é 漢", "fixture-device-$run",
        radarr = ApiConnection("https://radarr.fixture.invalid", "fixture-radarr-$run"),
        prowlarr = ApiConnection("https://prowlarr.fixture.invalid", "fixture-prowlarr-$run"),
        downloader = DownloadConnection("https://download.fixture.invalid", "fixture-user", "fixture-password-$run"),
    )

    private fun envelope() = requireNotNull(encrypted.getString("encrypted", null))
    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun requireStage(stage: String) {
        assertEquals(run, control.getString("run", null))
        assertEquals(stage, control.getString("stage", null))
    }

    private fun requireNewProcess(previous: String) {
        val samePid = control.getInt("$previous-pid", -1) == Process.myPid()
        val sameStart = control.getLong("$previous-start", -1) == Process.getStartElapsedRealtime()
        assertFalse("A new OS process, not a recreated adapter, is required", samePid && sameStart)
    }

    private fun stage(name: String) {
        check(control.edit().putString("run", run).putString("stage", name)
            .putInt("$name-pid", Process.myPid()).putLong("$name-start", Process.getStartElapsedRealtime()).commit())
    }

    private fun reportCheckpoint(name: String) {
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
            putString("starfish_checkpoint", name)
            putString("fixture_run", run)
            putInt("fixture_pid", Process.myPid())
            putInt("fixture_uid", Process.myUid())
            putString("envelope_sha256", control.getString("envelope-sha256", ""))
        })
    }

    private fun waitForHostDeath(name: String) {
        reportCheckpoint(name)
        CountDownLatch(1).await(90, TimeUnit.SECONDS)
        fail("PC driver did not terminate the live fixture process after its committed checkpoint")
    }

    @Test fun writeEncryptedConnectionAndWaitForHostDeath() {
        // Only our self-instrumenting UID's fixtures. Never use a viewer's package/namespace.
        check(control.edit().clear().commit())
        check(encrypted.edit().clear().commit())
        keys.deleteEntry(alias)
        val store = SessionStore(context)
        store.save(sample())
        assertEquals(sample(), store.read())
        assertFalse(envelope().contains(sample().token))
        check(control.edit().putString("envelope-sha256", digest(envelope())).commit())
        stage("saved")
        waitForHostDeath("saved")
    }

    @Test fun restoreEncryptedConnectionInCommonModelAfterForcedDeath() = runBlocking {
        requireStage("saved")
        requireNewProcess("saved")
        assertEquals(control.getString("envelope-sha256", null), digest(envelope()))
        assertEquals(sample(), SessionStore(context).read())
        withModel { model, requests ->
            val state = loaded(model)
            assertEquals(sample(), state.session)
            assertEquals("fixture-film", state.items.single().id)
            assertEquals(3, requests.get())
            assertFalse(state.startupFailed)
            assertNull(state.error)
            // Merely restoring/refreshing must not replace the persisted envelope/key.
            assertEquals(control.getString("envelope-sha256", null), digest(envelope()))
        }
        stage("restored")
        reportCheckpoint("restored")
    }

    @Test fun verifiedCommonSignOutAndWaitForHostDeath() = runBlocking {
        requireStage("restored")
        requireNewProcess("saved")
        requireNewProcess("restored")
        withModel { model, _ ->
            loaded(model)
            withContext(Dispatchers.Main) { model.signOut() }
            val removed = withTimeout(10_000) { model.state.first {
                !it.booting && !it.busy && !it.startupFailed && it.connectionMessage != null
            } }
            assertNull(removed.session)
            assertTrue(removed.items.isEmpty())
            assertEquals("Saved connection removed from this device. Sign in again.", removed.connectionMessage)
            assertNull(SessionStore(context).read())
            assertTrue(encrypted.all.isEmpty())
        }
        stage("removed")
        waitForHostDeath("removed")
    }

    @Test fun verifiedRemovalStaysAbsentInCommonModelAfterForcedDeath() = runBlocking {
        requireStage("removed")
        requireNewProcess("removed")
        assertTrue(encrypted.all.isEmpty())
        assertNull(SessionStore(context).read())
        withModel { model, requests ->
            val state = withTimeout(10_000) { model.state.first { !it.booting } }
            assertFalse(state.startupFailed)
            assertNull(state.session)
            assertTrue(state.items.isEmpty())
            assertEquals(0, requests.get())
        }
        stage("absent")
        reportCheckpoint("absent")
    }

    @Test fun cleanFixture() {
        check(control.getString("run", null) in setOf(null, run))
        keys.deleteEntry(alias)
        check(context.deleteSharedPreferences("session"))
        check(context.deleteSharedPreferences("session-process-fixture"))
    }

    private suspend fun loaded(model: LibraryModel): LibraryState = withTimeout(10_000) {
        model.state.first { !it.booting && !it.loading && it.items.isNotEmpty() }
    }

    /** Real common model/store; only metadata HTTP, settings and cache are fixture adapters. */
    private suspend fun withModel(block: suspend (LibraryModel, AtomicInteger) -> Unit) {
        val requests = AtomicInteger()
        val session = sample()
        val client = HttpClient(MockEngine { request ->
            check(request.url.host == "fixture.invalid")
            check(tokenOf(request.headers["Authorization"]) == session.token)
            check(request.url.parameters.names().none { it.equals("api_key", true) || it.equals("token", true) })
            val body = when {
                request.method == HttpMethod.Get && request.url.encodedPath in setOf("/starfish/Items", "/starfish/UserItems/Resume") -> {
                    check(request.url.parameters["UserId"] == session.userId)
                    requests.incrementAndGet()
                    """{"Items":[{"Id":"fixture-film","Name":"Process fixture film","Type":"Movie"}],"TotalRecordCount":1}"""
                }
                request.method == HttpMethod.Post && request.url.encodedPath == "/starfish/Sessions/Logout" -> "{}"
                else -> error("Unexpected process-fixture service request")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        val runtime = ClientRuntime(client, object : MetadataStorage {
            override fun activate(session: Session) = CacheLease("process-fixture", run)
            override fun invalidate(lease: CacheLease) {}
            override fun read(lease: CacheLease, name: String): CachedMetadata? = null
            override fun write(lease: CacheLease, name: String, json: String) {}
            override fun purge(lease: CacheLease) = true
        }, SessionStore(context), object : ClientSettings {
            override fun deviceId() = session.deviceId
            override fun autoplay(session: Session) = false
            override fun setAutoplay(session: Session, enabled: Boolean) = error("Not a settings persistence fixture")
        }, object : ClientClock {
            override fun epochMillis() = System.currentTimeMillis()
            override fun elapsedMillis() = SystemClock.elapsedRealtime()
        }, buildJsonObject {}, "Isolated process fixture")
        val owner = withContext(Dispatchers.Main) { LibraryOwner(runtime) }
        try {
            block(owner.model, requests)
        } finally {
            withContext(Dispatchers.Main) { owner.close() }
            client.close()
        }
    }
}
