package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class LibraryAvailabilityTest {
    private val session = Session("https://library.example", "viewer-token", "viewer", "Viewer", "device",
        seerrUrl = "https://requests.example", seerrCookie = "connect.sid=not-for-jellyfin", seerrUserId = 7)
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test fun readinessRequiresVerifiedProviderAndFreshAuthorizedSourceNotANameOrDeclaredAvailability() = runTest {
        var wrong = false
        val client = HttpClient(MockEngine { r ->
            assertEquals("library.example", r.url.host)
            assertEquals("viewer-token", tokenOf(r.headers["Authorization"]))
            assertNull(r.headers[HttpHeaders.Cookie])
            assertEquals("viewer", r.url.parameters["UserId"])
            if (r.url.encodedPath == "/Items") {
                assertEquals("40", r.url.parameters["Limit"])
                assertEquals("Arrival", r.url.parameters["SearchTerm"])
                assertNull(r.url.parameters["AnyProviderIdEquals"])
                respond("""{"Items":[{"Id":"wrong","Type":"Movie","ProviderIds":{"Tmdb":"999"}},{"Id":"right","Type":"Movie","ProviderIds":{"Tmdb":"123"}}],"TotalRecordCount":2}""", headers = json)
            } else {
                assertEquals("/Items/right", r.url.encodedPath)
                respond("""{"Id":"right","Type":"Movie","ProviderIds":{"Tmdb":"${if (wrong) 999 else 123}"},"MediaSources":[{"Id":"edition-hd"}]}""", headers = json)
            }
        }) { starfishDefaults() }
        try {
            val api = LibraryAvailability(client)
            assertEquals(LibraryMatch("right", "edition-hd"), api.check(session, CatalogTitle(123, "Arrival", "movie")).match)
            wrong = true
            val changed = api.check(session, CatalogTitle(123, "Arrival", "movie"))
            assertFalse(changed.confirmed); assertNull(changed.match)
        } finally { client.close() }
    }

    @Test fun truncatedOrAmbiguousCandidatesStayUnconfirmed() = runTest {
        var truncated = true
        val client = HttpClient(MockEngine {
            respond(if (truncated) """{"Items":[],"TotalRecordCount":41}"""
                else """{"Items":[{"Id":"a","Type":"Movie","ProviderIds":{"Tmdb":"123"}},{"Id":"b","Type":"Movie","ProviderIds":{"Tmdb":"123"}}],"TotalRecordCount":2}""", headers = json)
        }) { starfishDefaults() }
        try {
            val api = LibraryAvailability(client)
            assertFalse(api.check(session, CatalogTitle(123, "Arrival", "movie")).confirmed)
            truncated = false
            assertFalse(api.check(session, CatalogTitle(123, "Arrival", "movie")).confirmed)
        } finally { client.close() }
    }

    @Test fun mappedWrongProvidersMissingSourcesAndWrong4kEditionCannotEnablePlay() = runTest {
        var source = """[{"Id":"hd","MediaStreams":[{"Type":"Video","Width":1920}]}]"""
        var provider = "123"
        val client = HttpClient(MockEngine {
            respond("""{"Id":"mapped","Type":"Movie","ProviderIds":{"Tmdb":"$provider"},"MediaSources":$source}""", headers = json)
        }) { starfishDefaults() }
        try {
            val api = LibraryAvailability(client)
            val title = CatalogTitle(123, "Arrival", "movie", mappedLibraryId = "mapped")
            assertNull(api.check(session, title, true).match)
            assertEquals("hd", api.check(session, title).match?.sourceId)
            source = "[]"
            assertFalse(api.check(session, title).confirmed)
            provider = "999"
            assertFalse(api.check(session, title).confirmed)
        } finally { client.close() }
    }

    @Test fun imdbOnlyLibrariesMatchButAConflictingTmdbIdStillBlocksReadiness() = runTest {
        var conflict = false
        val client = HttpClient(MockEngine {
            val providers = if (conflict) """{"Imdb":"tt1234567","Tmdb":"999"}""" else """{"Imdb":"tt1234567"}"""
            respond("""{"Id":"mapped","Type":"Movie","ProviderIds":$providers,"MediaSources":[{"Id":"source"}]}""", headers = json)
        }) { starfishDefaults() }
        try {
            val title = CatalogTitle(123, "Arrival", "movie", mappedLibraryId = "mapped", imdbId = "tt1234567")
            assertEquals(LibraryMatch("mapped", "source"), LibraryAvailability(client).check(session, title).match)
            conflict = true
            assertFalse(LibraryAvailability(client).check(session, title).confirmed)
        } finally { client.close() }
    }

    @Test fun confirmedEmptyLibraryDoesNotBecomeReady() = runTest {
        val client = HttpClient(MockEngine { respond("""{"Items":[],"TotalRecordCount":0}""", headers = json) }) { starfishDefaults() }
        try {
            val check = LibraryAvailability(client).check(session, CatalogTitle(123, "Arrival", "movie", status = 5))
            assertTrue(check.confirmed); assertNull(check.match)
        } finally { client.close() }
    }
}
