package dev.finesse.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dev.finesse.core.FinesseService
import dev.finesse.core.Jellyfin
import dev.finesse.core.finesseDefaults
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.OkHttpClient

class FinesseApplication : Application(), ImageLoaderFactory {
    val transport by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
    }
    val client by lazy {
        HttpClient(OkHttp) {
            engine { preconfigured = transport }
            finesseDefaults()
        }
    }
    val jellyfin by lazy { Jellyfin(client) }
    val profile by lazy { deviceProfile() }
    val service by lazy { FinesseService(client) }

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
