import Foundation

// Production transform, independently executable on Linux. URL authorization is
// supplied by common Kotlin MediaAccess at the call site, not duplicated here.
enum HLSPlaylist {
    static func rewrite(_ playlist: String, source: URL, map: (URL) -> String?) -> String? {
        guard playlist.utf8.count <= 1_048_576 else { return nil }
        let lines = playlist.components(separatedBy: .newlines)
        guard lines.first == "#EXTM3U" else { return nil }
        func mapped(_ uri: String) -> String? {
            guard !uri.isEmpty, !uri.contains("{$"), let resolved = URL(string: uri, relativeTo: source)?.absoluteURL,
                  let target = map(resolved), !target.isEmpty, !target.contains("\r"), !target.contains("\n") else { return nil }
            return target
        }
        func attribute(_ text: Substring) -> String? {
            guard let equal = text.firstIndex(of: "=") else { return String(text) }
            let key = text[..<equal].trimmingCharacters(in: .whitespaces)
            guard key == "URI" || key.hasSuffix("-URI") else { return String(text) }
            let value = text[text.index(after: equal)...].trimmingCharacters(in: .whitespaces)
            guard value.count >= 2, value.first == "\"", value.last == "\"" else { return nil }
            let uri = String(value.dropFirst().dropLast())
            guard !uri.contains("\""), let target = mapped(uri) else { return nil }
            return String(text[...equal]) + "\"" + target + "\""
        }
        func tag(_ line: String) -> String? {
            guard line.hasPrefix("#EXT-X-"), let colon = line.firstIndex(of: ":") else { return line }
            var result = String(line[...colon])
            var start = line.index(after: colon)
            var quoted = false
            var count = 0
            for index in line[start...].indices {
                if line[index] == "\"" { quoted.toggle() }
                if line[index] == "," && !quoted {
                    guard let part = attribute(line[start..<index]), count < 64 else { return nil }
                    result += part + ","; start = line.index(after: index); count += 1
                }
            }
            guard !quoted, let part = attribute(line[start...]) else { return nil }
            result += part
            return result
        }
        var result: [String] = []
        var outputBytes = 0
        for original in lines {
            let line: String
            if original.hasPrefix("#") {
                guard let transformed = tag(original) else { return nil }; line = transformed
            } else if !original.trimmingCharacters(in: .whitespaces).isEmpty {
                guard let target = mapped(original.trimmingCharacters(in: .whitespaces)) else { return nil }; line = target
            } else { line = original }
            outputBytes += line.utf8.count + 1
            guard outputBytes <= 4_194_304 else { return nil }
            result.append(line)
        }
        return result.joined(separator: "\n")
    }
}
