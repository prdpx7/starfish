@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package dev.starfish.tv

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.starfish.core.*
import dev.starfish.platform.AndroidPlaybackSession
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.*
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@LooperMode(LooperMode.Mode.PAUSED)
class AndroidPlaybackSessionTest {
    @Test fun replacementCanBeConstructedBeforeThePreviousActiveBindingIsDisposed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val client = HttpClient(OkHttp)
        val runtime = ClientRuntime(client, object : MetadataStorage {
            override fun activate(session: Session) = error("No session in this lifetime test")
            override fun invalidate(lease: CacheLease) {}
            override fun read(lease: CacheLease, name: String): CachedMetadata? = null
            override fun write(lease: CacheLease, name: String, json: String) {}
            override fun purge(lease: CacheLease) = true
        }, object : SessionPersistence {
            override fun read(): Session? = null
            override fun save(session: Session) = error("No credentials in this lifetime test")
            override fun clear() {}
        }, object : ClientSettings {
            override fun deviceId() = "lifetime-fixture"
            override fun autoplay(session: Session) = false
            override fun setAutoplay(session: Session, enabled: Boolean) {}
        }, object : ClientClock {
            override fun epochMillis() = 1L
            override fun elapsedMillis() = 1L
        }, buildJsonObject {}, "Lifetime fixture")
        val owner = LibraryOwner(runtime)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val playback = dev.starfish.core.Playback(MediaItem("fixture", "Lifetime fixture"),
            "https://fixture.invalid/video.mp4", "source", "play-1", emptyMap(), "Direct play", server = "https://fixture.invalid")
        var previous: AndroidPlaybackSession? = null
        var replacement: AndroidPlaybackSession? = null
        try {
            previous = AndroidPlaybackSession(context, playback, owner.model, OkHttpClient(), scope, {}, {})
            previous.player.clearMediaItems() // Session lifetime only: never open a network/decoder source.
            previous.prepare(false)
            // Compose remember(newPlayback) runs before old DisposableEffect.onDispose.
            replacement = AndroidPlaybackSession(context, playback.copy(playSessionId = "play-2"), owner.model, OkHttpClient(), scope, {}, {})
            replacement.player.clearMediaItems()
            previous.close()
            previous = null
            replacement.prepare(false)
            replacement.prepare(false) // Idempotent activation must not register the ID twice.
        } finally {
            previous?.close()
            replacement?.close()
            scope.cancel()
            owner.close()
            client.close()
        }
    }
}
