package dev.starfish.platform

import android.app.Application
import android.os.SystemClock
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dev.starfish.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.http.HttpMethod
import java.io.IOException
import java.util.UUID
import okhttp3.Dispatcher
import okhttp3.OkHttpClient

/** Android adapters shared by the phone and TV; neither application owns service/domain logic. */
open class AndroidClientApplication : Application(), ImageLoaderFactory {
    protected open val deviceName = "Android phone"
    val transport by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .dispatcher(homeServerDispatcher())
            // jellyfin.local and similar names are answered by the server itself, never by a DNS server.
            .dns(LocalNameDns())
            .retryOnConnectionFailure(false).build()
    }
    val client by lazy {
        HttpClient(OkHttp) {
            engine {
                preconfigured = transport
                // Ktor otherwise re-enables retries after copying the supplied transport.
                config { retryOnConnectionFailure(false); dispatcher(homeServerDispatcher()) }
            }
            starfishDefaults()
            // An idle server connection can close before returning a read. Never retry submissions:
            // a lost request acknowledgement must be reconciled, not blindly posted twice.
            install(HttpRequestRetry) {
                maxRetries = 2
                retryOnExceptionIf { request, cause ->
                    request.method == HttpMethod.Get && cause is IOException
                }
                delayMillis { retry -> 150L * retry }
            }
        }
    }
    val profile get() = deviceProfile("Starfish $deviceName", this)
    val metadata by lazy { MetadataCache(this) }
    val sessions by lazy { SessionStore(this) }
    val runtime by lazy {
        ClientRuntime(client, metadata, sessions, AndroidSettings(this), object : ClientClock {
            override fun epochMillis() = System.currentTimeMillis()
            override fun elapsedMillis() = SystemClock.elapsedRealtime()
        }, { profile }, deviceName)
    }
    val jellyfin get() = runtime.jellyfin
    val seerr get() = runtime.seerr
    val availability get() = runtime.availability
    val backends get() = runtime.backends
    val tracking get() = runtime.tracking

    override fun onCreate() {
        super.onCreate()
        // Two one-time costs the first screen's pictures would otherwise wait on, paid while the activity starts:
        // opening the artwork cache (its index is read under a lock every first lookup waits for) and the
        // graphics context that uploads decoded pictures to the GPU.
        Thread({
            runCatching { coil.Coil.imageLoader(this).diskCache?.get("warm-up")?.close() }
            if (android.os.Build.VERSION.SDK_INT >= 26) runCatching {
                android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
                    .copy(android.graphics.Bitmap.Config.HARDWARE, false)?.recycle()
            }
        }, "starfish-warm-up").start()
    }

    override fun newImageLoader() = ImageLoader.Builder(this)
        .okHttpClient(transport)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
        .diskCache {
            DiskCache.Builder().directory(cacheDir.resolve("artwork"))
                .maxSizeBytes(64L * 1024 * 1024).build()
        }.crossfade(false).build()
}

/**
 * OkHttp allows 5 parallel calls per host name, ignoring the port. A home server usually runs Jellyfin, Seerr,
 * Radarr and qBittorrent on one address, so the default would queue posters and service reads behind each other.
 */
private fun homeServerDispatcher() = Dispatcher().apply { maxRequestsPerHost = 16 }

internal fun profileKey(session: Session) = MetadataPolicy.profileKey(session)

private class AndroidSettings(private val app: Application) : ClientSettings {
    override fun deviceId(): String = app.getSharedPreferences("device", 0).let { prefs ->
        prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("id", it).commit()) { "Could not save the device identity." }
        }
    }
    override fun autoplay(session: Session) = app.getSharedPreferences("viewing", 0)
        .getBoolean("${profileKey(session)}:autoplay", false)

    override fun setAutoplay(session: Session, enabled: Boolean) {
        check(app.getSharedPreferences("viewing", 0).edit()
            .putBoolean("${profileKey(session)}:autoplay", enabled).commit()) { "Could not save autoplay." }
    }
}
