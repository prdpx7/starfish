package dev.starfish.fixtures

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.SuccessResult
import dev.starfish.core.*
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Native UI fixtures only. No network, saved-viewer storage, or real service credentials. */
class BrowseFixture(context: Context, assets: AssetManager) : AutoCloseable {
    val session = Session("https://fixture.invalid", "browse-fixture", "fixture-viewer", "Sample viewer", "fixture-device")
    private val names = listOf("The Last Orbit", "The Wild Coast", "Beyond the Dunes", "After Hours", "A Higher Ground")
    private val images = listOf("orbit", "ocean", "desert", "city", "mountain")
    val movies = (0..19).map { index ->
        MediaItem(images[index % 5] + index, names[index % 5] + if (index < 5) "" else " · ${index + 1}",
            year = 2025, runtimeTicks = 60_000_000_000,
            overview = "A small crew follows one last signal into the unknown.",
            imageTags = mapOf("Primary" to "fixture-poster"), backdropTags = listOf("fixture-backdrop"))
    }
    val episode = MediaItem("episode", "The Crossing", type = "Episode", seriesId = "orbit0", seriesName = "The Last Orbit",
        season = 2, episode = 3, imageTags = mapOf("Primary" to "fixture-episode"),
        seriesImageTag = "fixture-poster", parentBackdropId = "orbit0", parentBackdropTags = listOf("fixture-backdrop"),
        runtimeTicks = 24_000_000_000, userData = UserData(positionTicks = 6_000_000_000),
        overview = "A signal from beyond the familiar brings the crew to a difficult choice.")
    val imageRoutes = ConcurrentHashMap.newKeySet<String>()
    private val imageLoader = ImageLoader.Builder(context).components {
        add(Interceptor { chain ->
            val url = URI(chain.request.data.toString())
            check(url.host == "fixture.invalid") { "Fixture artwork cannot leave its synthetic origin" }
            check(chain.request.headers["X-Emby-Token"] == session.token)
            val id = url.path.split('/')[2]
            val image = if (id == "episode") "orbit" else images.first { id.startsWith(it) }
            val bitmap = assets.open("$image.jpg").use(BitmapFactory::decodeStream)
            val picture = if (url.path.endsWith("/Primary") && id != "episode") {
                val width = (bitmap.height * 2 / 3).coerceAtMost(bitmap.width)
                Bitmap.createBitmap(bitmap, (bitmap.width - width) / 2, 0, width, bitmap.height)
            } else bitmap
            imageRoutes += url.path
            SuccessResult(BitmapDrawable(context.resources, picture), chain.request, DataSource.MEMORY)
        })
    }.build().also(Coil::setImageLoader)
    private val client = HttpClient(MockEngine { request ->
        check(request.method == HttpMethod.Get) { "Browse fixture never performs service mutations" }
        val detail = (movies + episode).firstOrNull { request.url.encodedPath == "/Items/${it.id}" }
        if (detail != null) return@MockEngine respond(StarfishJson.encodeToString(MediaItem.serializer(), detail),
            headers = headersOf(HttpHeaders.ContentType, "application/json"))
        val items = when {
            request.url.encodedPath == "/UserItems/Resume" -> listOf(episode)
            request.url.encodedPath.endsWith("/Items") -> movies
            else -> error("Unexpected browse route: ${request.url.encodedPath}")
        }
        respond(StarfishJson.encodeToString(ItemPage.serializer(), ItemPage(items, items.size)),
            headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }) { starfishDefaults() }
    val runtime = ClientRuntime(client, object : MetadataStorage {
        override fun activate(session: Session) = CacheLease("browse-fixture", "lease")
        override fun invalidate(lease: CacheLease) = Unit
        override fun read(lease: CacheLease, name: String): CachedMetadata? = null
        override fun write(lease: CacheLease, name: String, json: String) = Unit
        override fun purge(lease: CacheLease) = true
    }, object : SessionPersistence {
        override fun read() = session
        override fun save(session: Session) = error("Browse fixture cannot save credentials")
        override fun clear() = error("Browse fixture cannot remove credentials")
    }, object : ClientSettings {
        override fun deviceId() = "fixture-device"
        override fun autoplay(session: Session) = false
        override fun setAutoplay(session: Session, enabled: Boolean) = error("Browse fixture cannot change preferences")
    }, object : ClientClock {
        override fun epochMillis() = System.currentTimeMillis()
        override fun elapsedMillis() = SystemClock.elapsedRealtime()
    }, kotlinx.serialization.json.buildJsonObject {}, "Browse fixture")

    override fun close() { client.close(); imageLoader.shutdown(); Coil.reset() }
}
