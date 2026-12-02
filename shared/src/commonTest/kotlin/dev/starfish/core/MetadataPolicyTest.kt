package dev.starfish.core

import kotlin.test.*

class MetadataPolicyTest {
    private val session = Session("https://library.invalid", "fixture-token", "viewer", "Viewer", "device")

    @Test fun profileAndServiceScopesDoNotBorrowAnotherViewersCache() {
        assertNotEquals(MetadataPolicy.scope(session), MetadataPolicy.scope(session.copy(userId = "other")))
        assertNotEquals(MetadataPolicy.scope(session), MetadataPolicy.scope(session.copy(server = "https://other.invalid")))
        assertNotEquals(MetadataPolicy.scope(session), MetadataPolicy.scope(session.copy(seerrUrl = "https://requests.invalid", seerrUserId = 4)))
        assertNotEquals(MetadataPolicy.scope(session), MetadataPolicy.scope(session.copy(downloader = DownloadConnection("https://downloads.invalid", "owner", "fixture"))))
        assertNotEquals(MetadataPolicy.profileKey(session), MetadataPolicy.profileKey(session.copy(userId = "other")))
    }

    @Test fun CredentialRotationDoesNotChangeNonSecretMetadataIdentity() {
        assertEquals(MetadataPolicy.scope(session), MetadataPolicy.scope(session.copy(token = "rotated", deviceId = "new-device")))
        assertEquals(64, MetadataPolicy.scope(session).length)
        assertFalse(MetadataPolicy.scope(session).contains("viewer"))
    }

    @Test fun swiftMediaBoundaryStripsCredentialQueriesAndRejectsForeignOrEscapingUrls() {
        assertEquals("https://library.invalid/base/video?quality=1", MediaAccess.url("https://library.invalid/base", "/base/video?ApiKey=fixture&quality=1"))
        assertNull(MediaAccess.url("https://library.invalid/base", "https://foreign.invalid/base/video"))
        assertNull(MediaAccess.url("https://library.invalid/base", "/base/%2e%2e/private"))
    }
}
