import XCTest
import StarfishCore
@testable import Starfish

final class StorageTests: XCTestCase {
    private func session(_ user: String = "viewer") -> Session {
        Session(server: "https://fixture.invalid", token: "fixture-token", userId: user, userName: "Sample viewer", deviceId: "device",
                seerrUrl: nil, seerrCookie: nil, seerrUserId: nil, radarr: nil, prowlarr: nil, downloader: nil, proxyOrigin: nil)
    }
    private func cache(_ clock: @escaping () -> Int64 = { 1_800_000_000_000 }) -> AppleMetadata {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        addTeardownBlock { try FileManager.default.removeItem(at: folder) }
        return AppleMetadata(file: folder.appendingPathComponent("metadata.sqlite"), now: clock)
    }
    func testReplacingSnapshotKeepsOnlyCurrentRowsAndOriginalTimestamp() {
        var now: Int64 = 1_800_000_000_000
        let cache = cache { now }
        let lease = cache.activate(session: session())
        cache.write(lease: lease, name: "home", json: "first")
        now += 500
        XCTAssertEqual(cache.read(lease: lease, name: "home")?.savedAt, now - 500)
        cache.write(lease: lease, name: "home", json: "replacement")
        XCTAssertEqual(cache.read(lease: lease, name: "home")?.json, "replacement")
        XCTAssertEqual(cache.read(lease: lease, name: "home")?.savedAt, now)
    }
    func testLeaseRejectsLateReadsAndWritesAfterViewerReplacement() {
        let cache = cache()
        let old = cache.activate(session: session())
        cache.write(lease: old, name: "home", json: "private")
        let next = cache.activate(session: session("other"))
        cache.write(lease: old, name: "home", json: "late")
        XCTAssertNil(cache.read(lease: old, name: "home"))
        XCTAssertNil(cache.read(lease: next, name: "home"))
        cache.invalidate(lease: old)
        cache.write(lease: next, name: "home", json: "new viewer")
        XCTAssertEqual(cache.read(lease: next, name: "home")?.json, "new viewer")
        XCTAssertTrue(cache.purge(lease: next))
        XCTAssertNil(cache.read(lease: next, name: "home"))
    }
    func testExpiryEntrySizeAndLruBoundActuallyEvict() {
        var now: Int64 = 1_800_000_000_000
        let cache = cache { now }
        let lease = cache.activate(session: session())
        for index in 0...Int(MetadataPolicy.shared.maxEntries) {
            cache.write(lease: lease, name: "row\(index)", json: "value"); now += 1
        }
        XCTAssertNil(cache.read(lease: lease, name: "row0"))
        XCTAssertNotNil(cache.read(lease: lease, name: "row1"))
        cache.write(lease: lease, name: "row1", json: String(repeating: "x", count: Int(MetadataPolicy.shared.maxEntryBytes) + 1))
        XCTAssertNil(cache.read(lease: lease, name: "row1"))
        now += MetadataPolicy.shared.maxAgeMillis + 1
        XCTAssertNil(cache.read(lease: lease, name: "row2"))
    }
    func testUnreadableSessionThrowsThroughTheCommonProtocolInsteadOfReturningSignedOut() throws {
        let keychain = AppleKeychain(service: "dev.starfish.tests.\(UUID().uuidString)")
        let sessions: SessionPersistence = AppleSessions(keychain: keychain)
        defer { try? sessions.clear_() }
        XCTAssertNil(try sessions.read())
        try keychain.save(Data([0xff]), account: "connection")
        XCTAssertThrowsError(try sessions.read())
        XCTAssertEqual(try keychain.read("connection"), Data([0xff]))
    }
    func testUnreadableAutoplayThrowsThroughTheCommonProtocolInsteadOfReturningOff() throws {
        let keychain = AppleKeychain(service: "dev.starfish.tests.\(UUID().uuidString)")
        let settings: ClientSettings = AppleSettings(keychain: keychain)
        let account = "autoplay:" + MetadataPolicy.shared.profileKey(session: session())
        defer { try? keychain.remove(account) }
        XCTAssertFalse(try settings.autoplay(session: session()))
        try keychain.save(Data([2]), account: account)
        XCTAssertThrowsError(try settings.autoplay(session: session()))
        XCTAssertEqual(try keychain.read(account), Data([2]))
    }
    func testKeychainSessionAndSettingsStayInAnIsolatedTestService() throws {
        let keychain = AppleKeychain(service: "dev.starfish.tests.\(UUID().uuidString)")
        let sessions: SessionPersistence = AppleSessions(keychain: keychain)
        defer { try? sessions.clear_(); try? keychain.remove("device"); try? keychain.remove("autoplay:" + MetadataPolicy.shared.profileKey(session: session())) }
        XCTAssertNil(try sessions.read())
        try sessions.save(session: session())
        XCTAssertEqual(try sessions.read()?.userId, "viewer")
        let settings = AppleSettings(keychain: keychain)
        XCTAssertEqual(try settings.deviceId(), try settings.deviceId())
        XCTAssertFalse(try settings.autoplay(session: session()))
        try settings.setAutoplay(session: session(), enabled: true)
        XCTAssertTrue(try settings.autoplay(session: session()))
        XCTAssertFalse(try settings.autoplay(session: session("other")))
        try sessions.clear_()
        XCTAssertNil(try sessions.read())
    }
}
