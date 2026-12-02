package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlin.test.*
import kotlinx.coroutines.test.runTest

class OwnerReleaseChoiceTest {
    private val hash = "c".repeat(40)
    private val magnet = "magnet:?xt=urn:btih:${hash.uppercase()}&dn=fixture"
    private val s = Session("https://jellyfin.invalid", "fixture-viewer-token", "viewer", "Viewer", "device",
        radarr = ApiConnection("https://arr.invalid", "fixture-arr-key"),
        prowlarr = ApiConnection("https://prowlarr.invalid", "fixture-prowlarr-key"),
        downloader = DownloadConnection("https://qbit.invalid", "fixture-user", "fixture-password"))
    private val request = RequestStatus(33, 123, "movie", "Fixture: The Legend", stage = "acquiring")
    private val candidate = ReleaseCandidate("guid-1", 4, "Fixture - The Legend [HIN-EN] 720p", "Fixture indexer",
        2_000_000, 9, "torrent", magnet, hash)

    private inner class Fixture {
        var listed = false
        var tags = "starfish-radarr-32"
        var category = "radarr"
        var progress = 1.0
        var score = 100
        var commandStatus: String? = null
        var savePath = "/dl/Fixture The Legend (1993)"
        val adds = mutableListOf<String>()
        val imports = mutableListOf<String>()
        val client = HttpClient(MockEngine { r ->
            val json = headersOf(HttpHeaders.ContentType, "application/json")
            fun body() = (r.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            when (r.url.host) {
                "arr.invalid" -> {
                    assertEquals("fixture-arr-key", r.headers["X-Api-Key"])
                    when (r.url.encodedPath) {
                        "/api/v3/movie" -> respond("""[{"id":32,"tmdbId":123,"title":"Fixture: The Legend","year":1993,"monitored":true,"hasFile":false,"qualityProfileId":8}]""", headers = json)
                        "/api/v3/queue" -> respond("""{"records":[]}""", headers = json)
                        "/api/v3/history" -> respond("""{"records":[]}""", headers = json)
                        "/api/v3/downloadclient" -> respond("""[
                            {"enable":false,"protocol":"torrent","implementation":"QBittorrent","fields":[{"name":"movieCategory","value":"old"}]},
                            {"enable":true,"protocol":"torrent","implementation":"QBittorrent","fields":[{"name":"host","value":"x"},{"name":"movieCategory","value":"radarr"}]}
                        ]""", headers = json)
                        "/api/v3/qualityprofile/8" -> respond("""{"id":8,"minFormatScore":100}""", headers = json)
                        "/api/v3/manualimport" -> {
                            assertEquals("/dl/Fixture The Legend (1993)", r.url.parameters["folder"])
                            assertNull(r.url.parameters["downloadId"])
                            assertNull(r.url.parameters["movieId"])
                            respond("""[
                                {"path":"/dl/Fixture The Legend (1993)/sample.mkv","size":10,"movie":{"id":32},"quality":{"quality":{"id":4}},"languages":[{"id":1,"name":"English"}],"customFormatScore":0,"rejections":[{"reason":"Sample"}]},
                                {"path":"/dl/Fixture The Legend (1993)/movie.mkv","size":2000,"movie":{"id":32},"quality":{"quality":{"id":4}},"languages":[{"id":26,"name":"Hindi"},{"id":1,"name":"English"}],"customFormatScore":$score,"rejections":[]}
                            ]""", headers = json)
                        }
                        "/api/v3/command" -> if (r.method == HttpMethod.Post) {
                            imports += body()
                            respond("""{"id":7,"name":"ManualImport","status":"queued"}""", headers = json)
                        } else respond(commandStatus?.let {
                            """[{"id":7,"name":"ManualImport","status":"$it","body":{"files":[{"downloadId":"${hash.uppercase()}"}]}}]"""
                        } ?: "[]", headers = json)
                        else -> error("Unexpected Radarr path ${r.url.encodedPath}")
                    }
                }
                "prowlarr.invalid" -> if (r.url.encodedPath == "/4/download") {
                    assertEquals("fixture-link-key", r.url.parameters["apikey"])
                    respond("", HttpStatusCode.MovedPermanently, headersOf(HttpHeaders.Location, "$magnet&tr=udp%3A%2F%2Ftracker.invalid"))
                } else {
                    assertEquals("fixture-prowlarr-key", r.headers["X-Api-Key"])
                    respond("""[
                        {"guid":"guid-1","indexerId":4,"indexer":"Fixture indexer","title":"${candidate.title}","size":2000000,"seeders":9,"protocol":"torrent","magnetUrl":"$magnet","infoHash":"${hash.uppercase()}"},
                        {"guid":"guid-2","indexerId":4,"title":"Fixture The Legend no identity","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:${"d".repeat(40)}","infoHash":"not-a-hash"},
                        {"guid":"guid-3","indexerId":5,"title":"Fixture The Legend usenet","protocol":"usenet","infoHash":"${"f".repeat(40)}"}
                    ]""", headers = json)
                }
                "qbit.invalid" -> when (r.url.encodedPath) {
                    "/api/v2/auth/login" -> respond("Ok.", headers = headersOf(HttpHeaders.SetCookie, "SID=fixture; HttpOnly"))
                    "/api/v2/app/defaultSavePath" -> respond("/dl/")
                    "/api/v2/torrents/add" -> { adds += body(); listed = true; respond("Ok.") }
                    "/api/v2/torrents/info" -> respond(if (!listed) "[]" else
                        """[{"hash":"$hash","name":"Fixture - The Legend","state":"${if (progress == 1.0) "stalledUP" else "downloading"}","progress":$progress,"category":"$category","tags":"$tags","save_path":"$savePath","content_path":"$savePath/movie.mkv"}]""", headers = json)
                    else -> error("Unexpected downloader path")
                }
                else -> error("Credentials reached an unexpected origin")
            }
        }) { starfishDefaults() }
    }

    @Test fun releaseFolderIsTheTitleRadarrCanParse() {
        assertEquals("Ramayana The Legend of Prince Rama (1997)", releaseFolderName(ArrMovie(34, 84092, title = "Ramayana: The Legend of Prince Rama", year = 1997)))
        assertFailsWith<IllegalStateException> { releaseFolderName(ArrMovie(34, 84092, title = "No year")) }
    }

    @Test fun titleHelpersMatchSignificantWordsAndTreatLanguagesAsClaims() {
        assertEquals("ramayana the legend of prince rama", releaseQuery("Ramayana: The Legend of Prince Rama"))
        assertTrue(matchesRequestedTitle("Ramayana: The Legend of Prince Rama", "Ramayana.The.Legend.of.Prince.Rama.1992.DVDRip"))
        assertFalse(matchesRequestedTitle("Ramayana: The Legend of Prince Rama", "Ramayana 2025 Hindi WEB-DL"))
        assertEquals(listOf("Hindi", "English", "Russian"), titleLanguageClaims("Ramayana [HIN-EN-RUS]"))
        assertEquals(emptyList(), titleLanguageClaims("Ramayana (Color Graded) [720p][OrangeFlash]"))
    }

    @Test fun searchKeepsOnlyTorrentsWhoseMagnetCarriesTheAdvertisedHash() = runTest {
        val f = Fixture()
        try {
            val found = BackendClients(f.client).searchReleases(s.prowlarr!!, "fixture the legend")
            assertEquals(listOf("guid-1"), found.map { it.guid })
            assertEquals(hash, found.single().torrentHash)
        } finally { f.client.close() }
    }

    @Test fun prowlarrLinkIsResolvedToAPlainMagnetOnlyOnItsOwnOrigin() = runTest {
        val f = Fixture()
        try {
            val backends = BackendClients(f.client)
            val proxied = candidate.copy(magnetUrl = "https://prowlarr.invalid/4/download?apikey=fixture-link-key&link=x")
            val resolved = backends.magnetFor(s.prowlarr!!, proxied)
            assertTrue(resolved.startsWith(magnet) && resolved.contains("tr="))
            assertFalse(resolved.contains("apikey"))
            // A foreign link is never fetched with the owner's key; the hash alone still identifies the torrent.
            val foreign = backends.magnetFor(s.prowlarr!!, candidate.copy(magnetUrl = "https://elsewhere.invalid/x"))
            assertEquals("magnet:?xt=urn:btih:$hash&dn=", foreign.substringBefore("Fixture"))
        } finally { f.client.close() }
    }

    @Test fun choiceIsAddedOnceInRadarrsCategoryWithTheMovieTag() = runTest {
        val f = Fixture()
        try {
            val backends = BackendClients(f.client)
            val added = backends.addTorrent(s, s.downloader!!, candidate, magnet, backends.movieCategory(s.radarr!!), ownerSelectionTag(32), "Fixture The Legend (1993)")
            assertEquals(hash, added.hash)
            val form = f.adds.single()
            assertTrue(form.contains("category=radarr") && form.contains("tags=starfish-radarr-32"))
            assertTrue(form.contains("urls=magnet") && form.contains("savepath=%2Fdl%2FFixture+The+Legend+%281993%29"), form)
            // Already present with the same identity: no second add.
            backends.addTorrent(s, s.downloader!!, candidate, magnet, "radarr", ownerSelectionTag(32), "Fixture The Legend (1993)")
            assertEquals(1, f.adds.size)
        } finally { f.client.close() }
    }

    @Test fun existingTorrentOutsideStarfishIsNotClaimed() = runTest {
        val f = Fixture(); f.listed = true; f.tags = ""; f.category = "manual"
        try {
            assertFailsWith<IllegalStateException> {
                BackendClients(f.client).addTorrent(s, s.downloader!!, candidate, magnet, "radarr", ownerSelectionTag(32), "Fixture The Legend (1993)")
            }
            assertTrue(f.adds.isEmpty())
        } finally { f.client.close() }
    }

    @Test fun downloadingChoiceIsTrackedByTagAndLabelledAsTheOwnersChoice() = runTest {
        val f = Fixture(); f.listed = true; f.progress = 0.4
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals("downloading", result.stage)
            assertEquals(40.0, result.percent)
            assertEquals(hash, result.transfer?.hash)
            assertTrue(result.steps[2].detail.startsWith("You chose Fixture - The Legend in Starfish"))
            assertTrue(f.imports.isEmpty())
        } finally { f.client.close() }
    }

    @Test fun completedChoiceIsImportedOnlyWhenRadarrScoresTheActualFile() = runTest {
        val f = Fixture(); f.listed = true
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals("importing", result.stage)
            assertEquals("active", result.steps[4].status)
            assertTrue(result.steps[4].detail.contains("Hindi, English"), result.steps[4].detail)
            val command = f.imports.single()
            assertTrue(command.contains("\"name\":\"ManualImport\"") && command.contains("/dl/Fixture The Legend (1993)/movie.mkv"))
            assertTrue(command.contains("\"downloadId\":\"${hash.uppercase()}\"") && command.contains("\"movieId\":32"))
            assertFalse(command.contains("sample.mkv"))
        } finally { f.client.close() }
    }

    @Test fun fileBelowProfileMinimumIsReportedAndNotImported() = runTest {
        val f = Fixture(); f.listed = true; f.score = 0
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals("import_failed", result.stage)
            assertEquals("unavailable", result.steps[4].status)
            assertTrue(result.steps[4].detail.contains("requires 100"))
            assertTrue(f.imports.isEmpty())
        } finally { f.client.close() }
    }

    @Test fun downloadOutsideItsOwnFolderIsNotPreviewedForTheMovie() = runTest {
        val f = Fixture(); f.listed = true; f.savePath = "/dl"
        try {
            val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
            assertEquals("unavailable", result.steps[4].status)
            assertTrue(result.steps[4].detail.contains("own movie folder"))
            assertTrue(f.imports.isEmpty())
        } finally { f.client.close() }
    }

    @Test fun importAlreadyRunningOrFailedIsNotResubmitted() = runTest {
        for (status in listOf("started", "failed", "completed")) {
            val f = Fixture(); f.listed = true; f.commandStatus = status
            try {
                val result = RequestTracking(BackendClients(f.client)).observe(s, request, null, 1000)
                assertTrue(f.imports.isEmpty())
                // "completed" with no movie file is a definite outcome, never "waiting" forever.
                assertEquals(if (status == "started") "active" else "unavailable", result.steps[4].status)
            } finally { f.client.close() }
        }
    }
}
