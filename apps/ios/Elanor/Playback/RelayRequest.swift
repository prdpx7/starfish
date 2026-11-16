import Foundation

// HTTP adaptation only. candidate remains untrusted until common MediaAccess authorizes it.
struct RelayRequest {
    static let maxHeaderBytes = 16_384
    static let maxTargetBytes = 12_288 // Leave room for the request line and AVFoundation headers.
    let candidate: String
    let head: Bool
    let range: String?

    private static func validIdentity(_ nonce: String, _ port: UInt16) -> Bool {
        port > 0 && nonce.utf8.count == 32 && nonce.utf8.allSatisfy {
            (48...57).contains($0) || (65...70).contains($0) || (97...102).contains($0)
        }
    }
    private static func validCandidate(_ value: String) -> Bool {
        !value.isEmpty && !value.unicodeScalars.contains { CharacterSet.controlCharacters.contains($0) }
    }
    static func localURL(_ candidate: String, nonce: String, port: UInt16) -> URL? {
        guard validIdentity(nonce, port), candidate.utf8.count <= maxTargetBytes, validCandidate(candidate) else { return nil }
        let target = "/\(nonce)/\(encode(Data(candidate.utf8)))"
        guard target.utf8.count <= maxTargetBytes else { return nil }
        return URL(string: "http://127.0.0.1:\(port)\(target)")
    }
    private static func encode(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
    private static func decode(_ payload: String) -> String? {
        guard !payload.isEmpty, payload.utf8.allSatisfy({
            (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 45 || $0 == 95
        }) else { return nil }
        var encoded = payload.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
        encoded += String(repeating: "=", count: (4 - encoded.count % 4) % 4)
        guard let bytes = Data(base64Encoded: encoded), encode(bytes) == payload,
              let value = String(data: bytes, encoding: .utf8), validCandidate(value) else { return nil }
        return value
    }
    private static func byteRange(_ value: String) -> String? {
        let unit = value.split(separator: "=", omittingEmptySubsequences: false)
        guard unit.count == 2, unit[0].lowercased() == "bytes" else { return nil }
        let bounds = unit[1].split(separator: "-", omittingEmptySubsequences: false)
        guard bounds.count == 2 else { return nil }
        func number(_ value: Substring) -> Int64? {
            guard !value.isEmpty, value.utf8.allSatisfy({ (48...57).contains($0) }) else { return nil }
            return Int64(value)
        }
        if bounds[0].isEmpty {
            guard let suffix = number(bounds[1]), suffix > 0 else { return nil }
            return "bytes=-\(suffix)"
        }
        guard let start = number(bounds[0]) else { return nil }
        if bounds[1].isEmpty { return "bytes=\(start)-" }
        guard let end = number(bounds[1]), end >= start else { return nil }
        return "bytes=\(start)-\(end)"
    }
    static func parse(_ bytes: Data, nonce: String, port: UInt16) -> RelayRequest? {
        // This one-request/Connection: close transport never consumes a body or pipeline.
        guard validIdentity(nonce, port), bytes.count <= maxHeaderBytes,
              let boundary = bytes.range(of: Data("\r\n\r\n".utf8)), boundary.upperBound == bytes.endIndex,
              let text = String(data: bytes.dropLast(4), encoding: .ascii) else { return nil }
        let lines = text.components(separatedBy: "\r\n")
        let request = (lines.first ?? "").split(separator: " ", omittingEmptySubsequences: false)
        guard request.count == 3, ["GET", "HEAD"].contains(String(request[0])), request[2] == "HTTP/1.1",
              request[1].utf8.count <= maxTargetBytes else { return nil }
        let parts = request[1].split(separator: "/", omittingEmptySubsequences: false)
        guard parts.count == 3, parts[0].isEmpty, parts[1] == nonce,
              let candidate = decode(String(parts[2])) else { return nil }
        var host: String?
        var range: String?
        var lengthSeen = false
        for line in lines.dropFirst() {
            guard let colon = line.firstIndex(of: ":") else { return nil }
            let name = line[..<colon]
            guard !name.isEmpty, name.utf8.allSatisfy({
                (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) ||
                    "!#$%&'*+-.^_`|~".utf8.contains($0)
            }) else { return nil }
            let raw = line[line.index(after: colon)...]
            guard raw.utf8.allSatisfy({ $0 == 9 || (32...126).contains($0) }) else { return nil }
            let value = raw.trimmingCharacters(in: CharacterSet(charactersIn: " \t"))
            switch name.lowercased() {
            case "host":
                guard host == nil, value == "127.0.0.1:\(port)" else { return nil }
                host = value
            case "range":
                guard range == nil, let single = byteRange(value) else { return nil }
                range = single
            case "content-length":
                guard !lengthSeen, value == "0" else { return nil }
                lengthSeen = true
            case "transfer-encoding": return nil
            default: break // No client-provided credentials or other headers are forwarded.
            }
        }
        guard host != nil else { return nil }
        return RelayRequest(candidate: candidate, head: request[0] == "HEAD", range: range)
    }
}
