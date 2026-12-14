package dev.starfish.tv

import dev.starfish.core.StarfishVersion
import org.junit.Assert.assertEquals
import org.junit.Test

/** Servers see the same version the TV's app info shows. */
class VersionTest {
    @Test fun theVersionSentToServersMatchesTheApp() = assertEquals(BuildConfig.VERSION_NAME, StarfishVersion)
}
