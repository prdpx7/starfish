import Foundation
import SwiftUI
import StarfishCore

private final class NoImageRedirects: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}
private actor ImageStore {
    static let shared = ImageStore()
    private let cache = NSCache<NSString, UIImage>()
    private let redirects = NoImageRedirects()
    private lazy var transport: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil; config.httpCookieStorage = nil; config.urlCredentialStorage = nil
        config.httpShouldSetCookies = false; config.timeoutIntervalForRequest = 15
        config.httpMaximumConnectionsPerHost = 2
        return URLSession(configuration: config, delegate: redirects, delegateQueue: nil)
    }()
    init() { cache.totalCostLimit = 32 * 1024 * 1024; cache.countLimit = 128 }
    func image(_ request: URLRequest, key: String) async -> UIImage? {
        if let cached = cache.object(forKey: key as NSString) { return cached }
        do {
            let (bytes, response) = try await transport.bytes(for: request)
            guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                  response.expectedContentLength <= 8 * 1024 * 1024 else { return nil }
            var data = Data()
            for try await byte in bytes {
                if data.count >= 8 * 1024 * 1024 { return nil }
                data.append(byte)
            }
            try Task.checkCancellation()
            guard let image = UIImage(data: data), image.size.width * image.size.height <= 4_000_000,
                  let prepared = await image.byPreparingForDisplay() else { return nil }
            cache.setObject(prepared, forKey: key as NSString, cost: Int(prepared.size.width * prepared.size.height * 4))
            return prepared
        } catch { return nil }
    }
}
struct Artwork: View {
    let item: MediaItem
    let session: Session
    var backdrop = false
    @State private var image: UIImage?
    private var tag: String? { backdrop ? item.backdropTags.first : item.imageTags["Primary"] }
    private var key: String { "\(session.server)/\(session.userId)/\(item.id)/\(backdrop)/\(tag ?? "")" }
    var body: some View {
        ZStack {
            StarfishColor.raised
            if let image { Image(uiImage: image).resizable().scaledToFill() }
            else { Text(String(item.name.prefix(1))).font(.system(size: 40)).foregroundStyle(StarfishColor.secondary) }
        }.clipped().accessibilityHidden(true)
        .task(id: key) {
            image = nil
            guard let tag, var address = URLComponents(string: session.server) else { return }
            address.path = address.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                .split(separator: "/").map(String.init).joined(separator: "/")
            address.path = "/" + address.path + (address.path.isEmpty ? "" : "/") + "Items/\(item.id)/Images/\(backdrop ? "Backdrop/0" : "Primary")"
            address.queryItems = [URLQueryItem(name: "maxWidth", value: backdrop ? "900" : "420"), URLQueryItem(name: "quality", value: "85"), URLQueryItem(name: "tag", value: tag)]
            guard let candidate = address.string, let safe = MediaAccess.shared.url(server: session.server, candidate: candidate), let url = URL(string: safe) else { return }
            var request = URLRequest(url: url); request.setValue("MediaBrowser Client=\"Starfish\", Token=\"\(session.token)\"", forHTTPHeaderField: "Authorization")
            image = await ImageStore.shared.image(request, key: key)
        }
    }
}
