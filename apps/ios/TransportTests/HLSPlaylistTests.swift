import Foundation
import XCTest
@testable import AppleTransportLogic

final class HLSPlaylistTests: XCTestCase {
    private let source = URL(string: "https://library.invalid/base/hls/master.m3u8")!
    private func relay(_ url: URL) -> String? {
        guard url.scheme == "https", url.host == "library.invalid", url.path.hasPrefix("/base/") else { return nil }
        return "http://127.0.0.1:1234/cap/" + Data(url.absoluteString.utf8).base64EncodedString()
    }
    func testVariantSegmentsKeysAndSubtitleUrisAllPassThroughMapper() throws {
        let playlist = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=SUBTITLES,NAME="English",URI="subs/text.m3u8"
        #EXT-X-KEY:METHOD=AES-128,URI="key.bin"
        #EXT-X-STREAM-INF:BANDWIDTH=128000
        variant.m3u8
        #EXTINF:5,
        segment.ts
        """
        let result = try XCTUnwrap(HLSPlaylist.rewrite(playlist, source: source, map: relay))
        XCTAssertEqual(result.components(separatedBy: "http://127.0.0.1:1234/cap/").count - 1, 4)
        XCTAssertTrue(result.contains("#EXTINF:5,"))
        XCTAssertFalse(result.contains("URI=\"subs/"))
        XCTAssertFalse(result.contains("\nsegment.ts"))
    }
    func testParentRelativeSegmentsResolveBeforeScopeValidation() throws {
        let result = try XCTUnwrap(HLSPlaylist.rewrite("#EXTM3U\n../segment.ts", source: source, map: relay))
        XCTAssertTrue(result.contains(relay(URL(string: "https://library.invalid/base/segment.ts")!)!))
    }
    func testForeignVariantOrKeyRejectsEntirePlaylist() {
        for text in ["#EXTM3U\nhttps://foreign.invalid/video.ts", "#EXTM3U\n#EXT-X-KEY:URI=\"https://foreign.invalid/key\""] {
            XCTAssertNil(HLSPlaylist.rewrite(text, source: source, map: relay))
        }
    }
    func testBaseEscapeCannotBecomeAnAuthenticatedRequest() {
        XCTAssertNil(HLSPlaylist.rewrite("#EXTM3U\n../../private.ts", source: source, map: relay))
    }
    func testMalformedAndUnsupportedVariableUrisAreNotSilentlyUnrewritten() {
        for text in ["not a playlist", "#EXTM3Ubad\nsegment.ts", "#EXTM3U\n#EXT-X-MAP:URI=unquoted", "#EXTM3U\n#EXT-X-MAP:URI=\"ok.ts\",OTHER-URI=unquoted", "#EXTM3U\n{$unresolved}/video.ts"] {
            XCTAssertNil(HLSPlaylist.rewrite(text, source: source, map: relay))
        }
    }
    func testResponseAndMappedLineSizesAreBounded() {
        XCTAssertNil(HLSPlaylist.rewrite("#EXTM3U\n" + String(repeating: "x", count: 1_048_576), source: source, map: relay))
        XCTAssertNil(HLSPlaylist.rewrite("#EXTM3U\nsegment.ts", source: source) { _ in "local\ninjected" })
    }
    func testMetadataIsNotMistakenForUriAttributes() throws {
        let playlist = "#EXTM3U\n# Comment URI=not-an-address\n#EXT-X-MEDIA:NAME=\"English, URI=label\",URI=\"text.m3u8\"\n#EXTINF:5,a title URI=text\nsegment.ts"
        let result = try XCTUnwrap(HLSPlaylist.rewrite(playlist, source: source, map: relay))
        XCTAssertTrue(result.contains("English, URI=label"))
        XCTAssertTrue(result.contains("# Comment URI=not-an-address"))
        XCTAssertTrue(result.contains("#EXTINF:5,a title URI=text"))
        XCTAssertEqual(result.components(separatedBy: "http://127.0.0.1:1234/cap/").count - 1, 2)
    }
    func testMappedOutputCannotExpandWithoutBound() {
        XCTAssertNil(HLSPlaylist.rewrite("#EXTM3U\nsegment.ts", source: source) { _ in String(repeating: "x", count: 4_194_304) })
    }
    func testMultipleUriAttributesAndUnicodeMetadataKeepTheirBoundaries() throws {
        let result = try XCTUnwrap(HLSPlaylist.rewrite("#EXTM3U\n#EXT-X-TEST:NAME=\"日本語\",URI=\"a.ts\",OTHER-URI=\"b.ts\"", source: source, map: relay))
        XCTAssertTrue(result.contains("日本語"))
        XCTAssertEqual(result.components(separatedBy: "http://127.0.0.1:1234/cap/").count - 1, 2)
    }
}
