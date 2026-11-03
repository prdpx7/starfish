package dev.finesse.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dev.finesse.core.Seerr
import dev.finesse.core.LibraryAvailability
import dev.finesse.core.Jellyfin
import dev.finesse.core.finesseDefaults
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.OkHttpClient

class FinesseApplication : Application(), ImageLoaderFactory {
    val transport by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
    }
    val client by lazy {
        HttpClient(OkHttp) {
            engine {
                preconfigured = transport
                // Ktor's engine defaults otherwise re-enable retries on the preconfigured client.
                config { retryOnConnectionFailure(false) }
            }
            finesseDefaults()
        }
    }
    val jellyfin by lazy { Jellyfin(client) }
    val profile by lazy { deviceProfile() }
    val seerr by lazy { Seerr(client) }
    val availability by lazy { LibraryAvailability(client) }
    val backends by lazy { dev.finesse.core.BackendClients(client) }
    val tracking by lazy { dev.finesse.core.RequestTracking(backends) }
    internal val metadata by lazy { MetadataCache(this) }

    override fun newImageLoader() =
        ImageLoader.Builder(this)
            .okHttpClient(transport)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.15).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("artwork"))
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            .crossfade(false)
            .build()
}
