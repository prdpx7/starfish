package dev.starfish.tv

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.starfish.core.Session
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Seeds only the isolated benchmark package with a synthetic loopback viewer. */
@RunWith(AndroidJUnit4::class)
class BenchmarkSetupTest {
    @Test fun seedFixtureViewer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName == "dev.starfish.tv.benchmark")
        val origin = InstrumentationRegistry.getArguments().getString("fixtureOrigin")
        assumeTrue(origin != null)
        check(Regex("http://127\\.0\\.0\\.1:[0-9]+").matches(origin!!))
        SessionStore(context).save(Session(origin, "benchmark-fixture", "fixture", "Benchmark fixture", "benchmark-device"))
    }
}
