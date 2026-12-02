package dev.starfish.core

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ReleaseAssessmentTest {
    @Test fun onlyReleasesMappedToThisMovieCountAsCandidates() = runTest {
        val client = HttpClient(MockEngine { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("34", request.url.parameters["movieId"])
            assertEquals("fixture-key", request.headers["X-Api-Key"])
            respond("""[
                {"mappedMovieId":null,"approved":false,"rejections":["Unknown Movie"]},
                {"mappedMovieId":25,"approved":true},
                {"mappedMovieId":34,"approved":false,"rejections":["Below profile minimum"]},
                {"mappedMovieId":34,"approved":false,"rejections":["Below profile minimum"]}
            ]""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { starfishDefaults() }
        try {
            val assessment = BackendClients(client).releaseAssessment(ApiConnection("https://arr.invalid", "fixture-key"), 34, 21, 1234)
            assertEquals(21, assessment.requestId)
            assertEquals(2, assessment.matching)
            assertEquals(0, assessment.approved)
            assertFalse(assessment.incomplete)
            assertEquals(1234, assessment.checkedAt)
        } finally { client.close() }
    }

    @Test fun emptyReadDoesNotClaimIndexersFinishedOrAReleaseFailed() = runTest {
        val client = HttpClient(MockEngine { respond("[]", headers = headersOf(HttpHeaders.ContentType, "application/json")) }) { starfishDefaults() }
        try {
            val assessment = BackendClients(client).releaseAssessment(ApiConnection("https://arr.invalid", "fixture-key"), 34, 21, 1234)
            assertEquals(0, assessment.matching)
            assertEquals(0, assessment.approved)
        } finally { client.close() }
    }
}
