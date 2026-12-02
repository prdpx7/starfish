package dev.starfish.core

import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonObject

/** Synchronous platform storage calls are made on the model's I/O dispatcher. */
interface SessionPersistence {
    @Throws(Exception::class) fun read(): Session?
    @Throws(Exception::class) fun save(session: Session)
    @Throws(Exception::class) fun clear()
}

data class CacheLease(val scope: String, val token: String)
data class CachedMetadata(val json: String, val savedAt: Long)

/** An invalidated lease must reject late reads/writes, including after profile replacement. */
interface MetadataStorage {
    fun activate(session: Session): CacheLease
    fun invalidate(lease: CacheLease)
    fun read(lease: CacheLease, name: String): CachedMetadata?
    fun write(lease: CacheLease, name: String, json: String)
    fun purge(lease: CacheLease): Boolean
}

interface ClientSettings {
    @Throws(Exception::class) fun deviceId(): String
    @Throws(Exception::class) fun autoplay(session: Session): Boolean
    @Throws(Exception::class) fun setAutoplay(session: Session, enabled: Boolean)
}

interface ClientClock {
    fun epochMillis(): Long
    fun elapsedMillis(): Long
}

/** One instance per application. Platforms supply I/O and capabilities, not domain decisions. */
class ClientRuntime(
    val client: HttpClient,
    val metadata: MetadataStorage,
    val sessions: SessionPersistence,
    val settings: ClientSettings,
    val clock: ClientClock,
    profile: JsonObject,
    deviceName: String,
) {
    private var profileSource: (() -> JsonObject)? = null
    private val fixedProfile = profile
    /** Read on the model's I/O dispatcher during negotiation, never while building the UI shell. */
    val profile: JsonObject get() = profileSource?.invoke() ?: fixedProfile

    constructor(client: HttpClient, metadata: MetadataStorage, sessions: SessionPersistence,
        settings: ClientSettings, clock: ClientClock, profile: () -> JsonObject, deviceName: String) :
        this(client, metadata, sessions, settings, clock, JsonObject(emptyMap()), deviceName) {
        profileSource = profile
    }

    val jellyfin = Jellyfin(client, deviceName)
    val seerr = Seerr(client)
    val availability = LibraryAvailability(client)
    val backends = BackendClients(client)
    val tracking = RequestTracking(backends)
}
