package dev.starfish.tv

import androidx.test.core.app.ApplicationProvider
import dev.starfish.core.Session
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MetadataCacheTest {
    private val session = Session("https://media.example", "not-cached", "viewer", "Viewer", "device")

    @Test fun refreshedPagesReplaceMembershipAndConfirmedEmptyResultsClearOldItems() {
        MetadataCache(ApplicationProvider.getApplicationContext()).use { cache ->
            val lease = cache.activate(session)
            cache.write(lease, "home", "[\"one\",\"deleted\"]")
            cache.write(lease, "home", "[\"one\",\"new\"]")
            assertEquals("[\"one\",\"new\"]", cache.read(lease, "home")?.json)
            cache.write(lease, "home", "[]")
            assertEquals("[]", cache.read(lease, "home")?.json)
        }
    }

    @Test fun profilesAndServersAreIsolatedAndLateRepliesCannotRestorePurgedData() {
        MetadataCache(ApplicationProvider.getApplicationContext()).use { cache ->
            val old = cache.activate(session)
            cache.write(old, "home", "private old viewer")
            cache.invalidate(old)
            cache.purge(old)
            val next = cache.activate(session.copy(userId = "another"))
            cache.write(old, "home", "late reply")
            assertNull(cache.read(next, "home"))
            cache.write(next, "home", "another viewer")
            val sameViewerElsewhere = cache.activate(session.copy(userId = "another", server = "https://other.example"))
            assertNull(cache.read(sameViewerElsewhere, "home"))
            val returned = cache.activate(session)
            assertNull(cache.read(returned, "home"))
        }
    }

    @Test fun downstreamOriginsPartitionProgressEvenForTheSameViewer() {
        MetadataCache(ApplicationProvider.getApplicationContext()).use { cache ->
            val first = cache.activate(session.copy(radarr = dev.starfish.core.ApiConnection("https://arr-one.invalid", "fixture-one")))
            cache.write(first, "request:33", "last confirmed transfer")
            val next = cache.activate(session.copy(radarr = dev.starfish.core.ApiConnection("https://arr-two.invalid", "fixture-two")))
            assertNull(cache.read(next, "request:33"))
            cache.write(first, "request:33", "late transfer from another origin")
            assertNull(cache.read(next, "request:33"))
        }
    }

    @Test fun reconnectingTheSameProfileInvalidatesOldWriters() {
        MetadataCache(ApplicationProvider.getApplicationContext()).use { cache ->
            val first = cache.activate(session)
            val second = cache.activate(session)
            cache.write(second, "home", "fresh")
            cache.write(first, "home", "old")
            assertEquals("fresh", cache.read(second, "home")?.json)
        }
    }

    @Test fun metadataSurvivesReopenButExpiresWithoutAFrontendSweep() {
        var now = 100_000L
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        MetadataCache(context) { now }.use { cache ->
            cache.write(cache.activate(session), "home", "retained after a failed network read")
        }
        MetadataCache(context) { now }.use { cache ->
            val lease = cache.activate(session)
            assertNotNull(cache.read(lease, "home"))
            now += MetadataCache.MAX_AGE + 1
            assertNull(cache.read(lease, "home"))
        }
    }

    @Test fun entryCountBytesAndOversizedPayloadsStayBounded() {
        var now = 100_000L
        MetadataCache(ApplicationProvider.getApplicationContext()) { now++ }.use { cache ->
            val lease = cache.activate(session)
            repeat(70) { cache.write(lease, "query:$it", "{}") }
            assertNull(cache.read(lease, "query:0"))
            assertNotNull(cache.read(lease, "query:69"))
            cache.write(lease, "too-big", "x".repeat(MetadataCache.MAX_ENTRY_BYTES + 1))
            assertNull(cache.read(lease, "too-big"))
            repeat(30) { cache.write(lease, "large:$it", "x".repeat(100_000)) }
            cache.readableDatabase.rawQuery("SELECT COUNT(*),SUM(bytes) FROM metadata", null).use {
                assertTrue(it.moveToFirst())
                assertTrue(it.getInt(0) <= MetadataCache.MAX_ENTRIES)
                assertTrue(it.getLong(1) <= MetadataCache.MAX_BYTES)
            }
            assertNotNull(cache.read(lease, "large:29"))
        }
    }
}
