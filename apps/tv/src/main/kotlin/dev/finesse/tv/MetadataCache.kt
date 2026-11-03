package dev.finesse.tv

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import dev.finesse.core.Session
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

internal data class CacheLease(val scope: String, val token: String)
internal data class CachedMetadata(val json: String, val savedAt: Long)

/** Evictable metadata only. Credentials and personal choices never enter this database. */
internal class MetadataCache(
    context: Context,
    private val now: () -> Long = System::currentTimeMillis,
) : SQLiteOpenHelper(context, "metadata.sqlite", null, 1) {
    private val active = AtomicReference<CacheLease?>()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE metadata (
            scope TEXT NOT NULL, name TEXT NOT NULL, json TEXT NOT NULL,
            bytes INTEGER NOT NULL, saved_at INTEGER NOT NULL, accessed_at INTEGER NOT NULL,
            PRIMARY KEY(scope,name))""")
        db.execSQL("CREATE INDEX metadata_lru ON metadata(accessed_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS metadata")
        onCreate(db)
    }

    fun activate(session: Session): CacheLease {
        val identity = listOf(
            session.server, session.userId, session.seerrUrl.orEmpty(),
            session.seerrUserId?.toString().orEmpty(),
            session.radarr?.url.orEmpty(), session.prowlarr?.url.orEmpty(),
            session.downloader?.url.orEmpty(), session.downloader?.username.orEmpty(),
        ).joinToString("\n")
        val scope = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return CacheLease(scope, UUID.randomUUID().toString()).also { active.set(it) }
    }

    // Invalidate without disk I/O at logout. Purge follows on the I/O dispatcher.
    fun invalidate(lease: CacheLease) {
        active.compareAndSet(lease, null)
    }

    @Synchronized
    fun read(lease: CacheLease, name: String): CachedMetadata? {
        if (active.get() != lease) return null
        return try {
            val db = writableDatabase
            expire(db)
            val entry = db.rawQuery(
                "SELECT json,saved_at FROM metadata WHERE scope=? AND name=?",
                arrayOf(lease.scope, name),
            ).use {
                if (it.moveToFirst()) CachedMetadata(it.getString(0), it.getLong(1)) else null
            }
            if (entry != null) db.execSQL(
                "UPDATE metadata SET accessed_at=? WHERE scope=? AND name=?",
                arrayOf<Any>(now(), lease.scope, name),
            )
            entry
        } catch (_: SQLiteException) {
            // An unavailable cache must not prevent a live backend fetch.
            null
        }
    }

    @Synchronized
    fun write(lease: CacheLease, name: String, json: String) {
        if (active.get() != lease) return
        try {
            val db = writableDatabase
            val bytes = json.toByteArray().size
            if (bytes > MAX_ENTRY_BYTES) {
                db.delete("metadata", "scope=? AND name=?", arrayOf(lease.scope, name))
                return
            }
            db.beginTransaction()
            try {
                val time = now()
                val values = ContentValues().apply {
                    put("scope", lease.scope)
                    put("name", name)
                    put("json", json)
                    put("bytes", bytes)
                    put("saved_at", time)
                    put("accessed_at", time)
                }
                if (db.insertWithOnConflict("metadata", null, values, SQLiteDatabase.CONFLICT_REPLACE) == -1L)
                    throw SQLiteException("Metadata replacement failed")
                expire(db)
                evict(db)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (_: SQLiteException) {
            // Cache writes are optional; do not turn a successful fetch into a network error.
        }
    }

    private fun expire(db: SQLiteDatabase) {
        val time = now()
        db.delete("metadata", "saved_at<? OR saved_at>?",
            arrayOf((time - MAX_AGE).toString(), (time + 60_000).toString()))
    }

    private fun evict(db: SQLiteDatabase) {
        while (true) {
            val over = db.rawQuery("SELECT COUNT(*),COALESCE(SUM(bytes),0) FROM metadata", null).use {
                it.moveToFirst()
                it.getInt(0) > MAX_ENTRIES || it.getLong(1) > MAX_BYTES
            }
            if (!over) return
            db.execSQL("DELETE FROM metadata WHERE rowid=(SELECT rowid FROM metadata ORDER BY accessed_at,rowid LIMIT 1)")
        }
    }

    @Synchronized
    fun purge(lease: CacheLease): Boolean {
        invalidate(lease)
        return try {
            writableDatabase.delete("metadata", "scope=?", arrayOf(lease.scope))
            true
        } catch (_: SQLiteException) {
            false
        }
    }

    companion object {
        const val MAX_ENTRIES = 64
        const val MAX_BYTES = 2 * 1024 * 1024
        const val MAX_ENTRY_BYTES = 256 * 1024
        const val MAX_AGE = 24 * 60 * 60 * 1000L
    }
}
