import Foundation
import XCTest
@testable import AppleTransportLogic

final class RelayRequestTests: XCTestCase {
    private let nonce = "0123456789abcdef0123456789ABCDEF"
    private let port: UInt16 = 49152
    private let candidate = "https://fixture.invalid/jellyfin/Videos/item/stream.mp4?source=one"
    private func route(_ value: String? = nil) -> String {
        RelayRequest.localURL(value ?? candidate, nonce: nonce, port: port)!.path
    }
    private func bytes(_ target: String? = nil, method: String = "GET", version: String = "HTTP/1.1",
                       headers: [String]? = nil, tail: String = "") -> Data {
        Data((["\(method) \(target ?? route()) \(version)"] + (headers ?? ["Host: 127.0.0.1:\(port)"]) + ["", ""]).joined(separator: "\r\n").utf8) + Data(tail.utf8)
    }
    private func parse(_ data: Data) -> RelayRequest? { RelayRequest.parse(data, nonce: nonce, port: port) }

    func testGeneratedRouteRoundTripsUnicodeAndQueryWithoutNormalizingTheCandidate() throws {
        let value = "https://fixture.invalid/jellyfin/é漢/stream.mp4?source=a%2Fb&tag=one#fragment"
        let result = try XCTUnwrap(parse(bytes(route(value))))
        XCTAssertEqual(result.candidate, value)
        XCTAssertFalse(result.head)
        XCTAssertNil(result.range)
        let url = try XCTUnwrap(RelayRequest.localURL(value, nonce: nonce, port: port))
        XCTAssertEqual(url.host, "127.0.0.1")
        XCTAssertEqual(url.port, Int(port))
        XCTAssertNil(url.query)
        XCTAssertNil(url.fragment)
    }
    func testHeadAndCaseInsensitiveHeadersKeepASingleCanonicalByteRange() throws {
        let result = try XCTUnwrap(parse(bytes(method: "HEAD", headers: ["hOsT:\t127.0.0.1:\(port) ", "rAnGe: BYTES=10-20", "User-Agent: AppleCoreMedia fixture"])))
        XCTAssertTrue(result.head)
        XCTAssertEqual(result.range, "bytes=10-20")
        XCTAssertEqual(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Range: Bytes=00010-00020"]))?.range, "bytes=10-20")
    }
    func testOnlyTheActualLoopbackAuthorityIsAcceptedOnce() {
        for headers in [[], ["Host: attacker.invalid"], ["Host: localhost:\(port)"],
                        ["Host: 127.0.0.1:1"], ["Host: 127.0.0.1"],
                        ["Host: 127.0.0.1:\(port)", "Host: 127.0.0.1:\(port)"],
                        ["Host: 127.0.0.1:\(port), attacker.invalid"]] {
            XCTAssertNil(parse(bytes(headers: headers)), "Accepted invalid authority: \(headers)")
        }
    }
    func testTheCapabilityAndRouteHaveOneExactSpelling() {
        let path = route()
        for target in [path.replacingOccurrences(of: nonce, with: String(repeating: "0", count: 32)),
                       path.replacingOccurrences(of: nonce, with: nonce.lowercased()),
                       "/" + path, path + "/", path.replacingOccurrences(of: "/", with: "//"),
                       String(path.dropFirst()), path + "?extra=1", path + "#fragment",
                       "http://127.0.0.1:\(port)" + path] {
            XCTAssertNil(parse(bytes(target)), "Accepted alternate route: \(target)")
        }
    }
    func testEncodedCandidateMustUseCanonicalUnpaddedBase64url() {
        // QR decodes to the same byte as QQ with permissive decoders, but has nonzero pad bits.
        for payload in ["QQ==", "QR", "A", "!!!!", "_w", "", "QQ%3D%3D", "a+b/"] {
            XCTAssertNil(parse(bytes("/\(nonce)/\(payload)")), payload)
        }
        XCTAssertEqual(parse(bytes("/\(nonce)/QQ"))?.candidate, "A")
    }
    func testDecodedControlCharactersAndEmptyCandidatesAreRejected() {
        for value in ["", "https://fixture.invalid/\r\nInjected: yes", "https://fixture.invalid/\0", "https://fixture.invalid/\t"] {
            let payload = Data(value.utf8).base64EncodedString().replacingOccurrences(of: "+", with: "-")
                .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
            XCTAssertNil(parse(bytes("/\(nonce)/\(payload)")))
            XCTAssertNil(RelayRequest.localURL(value, nonce: nonce, port: port))
        }
    }
    func testRequestMustBeOneCompleteHeaderWithoutBodyOrPipelining() {
        let valid = bytes()
        XCTAssertNotNil(parse(valid))
        XCTAssertNil(parse(Data(valid.dropLast())))
        XCTAssertNil(parse(bytes(tail: "ignored body")))
        XCTAssertNil(parse(valid + valid))
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Content-Length: 1"])))
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Transfer-Encoding: chunked"])))
        XCTAssertNotNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Content-Length: 0"])))
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Content-Length: 0", "Content-Length: 0"])))
    }
    func testEveryIncompletePrefixRejectsUntilTheFinalHeaderTerminator() {
        let complete = bytes(headers: ["Host: 127.0.0.1:\(port)", "Range: bytes=10-"])
        for length in 0..<complete.count {
            XCTAssertNil(parse(Data(complete.prefix(length))), "Accepted a \(length)-byte prefix")
        }
        XCTAssertEqual(parse(complete)?.range, "bytes=10-")
    }
    func testNonAsciiHttpAndInvalidUtf8CandidatesAreRejected() {
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "X-Label: é漢"])))
        for invalid in [Data([0xff]), Data([0xc3, 0x28]), Data([0xed, 0xa0, 0x80])] {
            let encoded = invalid.base64EncodedString().replacingOccurrences(of: "+", with: "-")
                .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
            XCTAssertNil(parse(bytes("/\(nonce)/\(encoded)")))
        }
    }
    func testMalformedHeaderLinesFoldingAndControlBytesAreRejected() {
        for line in ["Missing-colon", " Range: bytes=0-1", "Host : attacker.invalid", "X-Bad: value\nInjected: value",
                     "X-Bad: \0", "X-Bad: \u{7f}", "X-Bad: \rvalue", ": empty-name"] {
            XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", line])), line)
        }
    }
    func testOnlyGetAndHeadWithAnExactHttp11RequestLineAreSupported() {
        XCTAssertNil(parse(bytes(method: "POST")))
        XCTAssertNil(parse(bytes(version: "HTTP/1.0")))
        for line in [" GET \(route()) HTTP/1.1", "GET  \(route()) HTTP/1.1", "GET \(route()) HTTP/1.1 "] {
            XCTAssertNil(parse(Data((line + "\r\nHost: 127.0.0.1:\(port)\r\n\r\n").utf8)))
        }
    }
    func testSingleClosedOpenAndSuffixRangesAreBoundedAndOrdered() {
        for range in ["bytes=0-1", "bytes=10-", "bytes=-500", "bytes=9223372036854775807-"] {
            XCTAssertEqual(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Range: \(range)"]))?.range, range)
        }
        for range in ["bytes=2-1", "bytes=-0", "bytes=9223372036854775808-", "bytes=-9223372036854775808",
                      "bytes=0-999999999999999999999", "bytes=0-1,3-4", "bytes=+1-2", "bytes=1 -2", "items=0-1", "bytes=-", "bytes=١-٢"] {
            XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Range: \(range)"])), range)
        }
    }
    func testDuplicateRangeIsRejectedRatherThanSilentlyChoosingTheLastValue() {
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Range: bytes=0-1", "range: bytes=5-6"])))
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "Range: bytes=0-1", "Range: bytes=0-1"])))
    }
    func testHeaderAndGeneratedTargetHaveExplicitByteBudgets() {
        let request = bytes(headers: ["Host: 127.0.0.1:\(port)", "X-Padding: " + String(repeating: "a", count: RelayRequest.maxHeaderBytes)])
        XCTAssertNil(parse(request))
        XCTAssertNil(RelayRequest.localURL(String(repeating: "a", count: RelayRequest.maxTargetBytes), nonce: nonce, port: port))
        let overhead = bytes(headers: ["Host: 127.0.0.1:\(port)", "X-Padding: "]).count
        let padding = String(repeating: "a", count: RelayRequest.maxHeaderBytes - overhead)
        let boundary = bytes(headers: ["Host: 127.0.0.1:\(port)", "X-Padding: " + padding])
        XCTAssertEqual(boundary.count, RelayRequest.maxHeaderBytes)
        XCTAssertNotNil(parse(boundary))
        XCTAssertNil(parse(bytes(headers: ["Host: 127.0.0.1:\(port)", "X-Padding: " + padding + "a"])))

        let candidateBudget = (RelayRequest.maxTargetBytes - nonce.utf8.count - 2) * 3 / 4
        let allowed = String(repeating: "a", count: candidateBudget)
        let target = route(allowed)
        XCTAssertEqual(target.utf8.count, RelayRequest.maxTargetBytes)
        XCTAssertEqual(parse(bytes(target))?.candidate, allowed)
        XCTAssertNil(RelayRequest.localURL(allowed + "a", nonce: nonce, port: port))
        let oversized = Data((allowed + "a").utf8).base64EncodedString().replacingOccurrences(of: "=", with: "")
        let oversizedRequest = bytes("/\(nonce)/\(oversized)")
        XCTAssertLessThan(oversizedRequest.count, RelayRequest.maxHeaderBytes)
        XCTAssertNil(parse(oversizedRequest))
        XCTAssertNil(RelayRequest.localURL(String(repeating: "漢", count: candidateBudget / 3 + 1), nonce: nonce, port: port))
    }
    func testInvalidListenerIdentityCannotGenerateOrAcceptARoute() {
        XCTAssertNil(RelayRequest.localURL(candidate, nonce: "short", port: port))
        XCTAssertNil(RelayRequest.localURL(candidate, nonce: nonce, port: 0))
        XCTAssertNil(RelayRequest.parse(bytes(), nonce: "short", port: port))
        XCTAssertNil(RelayRequest.parse(bytes(), nonce: nonce, port: 0))
    }
    func testTransportDecodingIsNotASubstituteForCommonUrlAuthorization() {
        // This parser is not allowed to invent a Swift allowlist or scrub credentials.
        // AuthenticatedMedia must still call common MediaAccess before any upstream request.
        let untrusted = "https://foreign.invalid/private?ApiKey=fixture"
        XCTAssertEqual(parse(bytes(route(untrusted)))?.candidate, untrusted)
    }
}
