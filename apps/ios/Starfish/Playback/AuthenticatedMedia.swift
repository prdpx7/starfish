import Foundation
import Network
import StarfishCore

// AVFoundation cannot publicly attach arbitrary auth headers to every HLS request.
// This per-player relay listens ONLY on loopback; it is not a deployed Starfish backend.
// A random, non-persisted capability protects the endpoint; credentials never enter URLs.
final class AuthenticatedMedia: NSObject, URLSessionDataDelegate {
    private let playback: Playback
    private let nonce = UUID().uuidString.replacingOccurrences(of: "-", with: "")
    private let queue = DispatchQueue(label: "dev.starfish.apple-media")
    private var listener: NWListener?
    private var port: UInt16?
    private var pending: [ObjectIdentifier: (connection: NWConnection, bytes: Data)] = [:]
    private var pumps: [Int: Pump] = [:]
    private var stopped = false
    private lazy var transport: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil; config.urlCredentialStorage = nil; config.httpCookieStorage = nil
        config.httpShouldSetCookies = false; config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 15
        // A progressive request can last the whole movie; this is not a segment timeout.
        config.timeoutIntervalForResource = 6 * 60 * 60
        config.httpMaximumConnectionsPerHost = 4
        let operations = OperationQueue(); operations.maxConcurrentOperationCount = 1; operations.underlyingQueue = queue
        return URLSession(configuration: config, delegate: self, delegateQueue: operations)
    }()
    private final class Pump {
        let connection: NWConnection
        let url: URL
        let head: Bool
        var playlist: Data?
        var chunked = false
        init(_ connection: NWConnection, _ url: URL, head: Bool) { self.connection = connection; self.url = url; self.head = head }
    }
    init(playback: Playback) { self.playback = playback }

    func start(ready: @escaping (URL) -> Void, failed: @escaping () -> Void) {
        queue.async { [self] in
            do {
                let parameters = NWParameters.tcp
                parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
                let socket = try NWListener(using: parameters, on: .any)
                listener = socket
                socket.newConnectionHandler = { [weak self] connection in self?.accept(connection) }
                socket.stateUpdateHandler = { [weak self] state in
                    guard let self, !self.stopped else { return }
                    switch state {
                    case .ready:
                        guard let port = socket.port?.rawValue else { failed(); return }
                        self.port = port
                        guard let local = self.localURL(self.playback.url) else { failed(); return }
                        ready(local)
                    case .failed: failed()
                    default: break
                    }
                }
                socket.start(queue: queue)
            } catch { failed() }
        }
    }
    func stop() {
        queue.async { [self] in
            guard !stopped else { return }; stopped = true
            listener?.cancel(); listener = nil
            for pump in pumps.values { pump.connection.cancel() }
            for item in pending.values { item.connection.cancel() }
            pumps.removeAll(); pending.removeAll(); transport.invalidateAndCancel()
        }
    }
    private func localURL(_ candidate: String) -> URL? {
        guard let port, let safe = MediaAccess.shared.url(server: playback.server, candidate: candidate) else { return nil }
        return RelayRequest.localURL(safe, nonce: nonce, port: port)
    }
    private func accept(_ connection: NWConnection) {
        guard !stopped, pending.count + pumps.count < 8 else { connection.cancel(); return }
        let id = ObjectIdentifier(connection)
        pending[id] = (connection, Data()); connection.start(queue: queue)
        queue.asyncAfter(deadline: .now() + 5) { [weak self] in
            if self?.pending.removeValue(forKey: id) != nil { connection.cancel() }
        }
        receive(connection)
    }
    private func receive(_ connection: NWConnection) {
        let id = ObjectIdentifier(connection)
        connection.receive(minimumIncompleteLength: 1, maximumLength: RelayRequest.maxHeaderBytes) { [weak self] data, _, ended, error in
            guard let self, !self.stopped, var bytes = self.pending[id]?.bytes else { connection.cancel(); return }
            if let data { bytes.append(data) }
            guard error == nil, bytes.count <= RelayRequest.maxHeaderBytes else { self.pending.removeValue(forKey: id); connection.cancel(); return }
            if bytes.range(of: Data("\r\n\r\n".utf8)) != nil {
                self.pending.removeValue(forKey: id); self.request(connection, bytes)
            } else if ended { self.pending.removeValue(forKey: id); connection.cancel() }
            else { self.pending[id] = (connection, bytes); self.receive(connection) }
        }
    }
    private func request(_ connection: NWConnection, _ bytes: Data) {
        guard let port, let request = RelayRequest.parse(bytes, nonce: nonce, port: port),
              let safe = MediaAccess.shared.url(server: playback.server, candidate: request.candidate),
              let url = URL(string: safe) else { reject(connection); return }
        let head = request.head
        var upstream = URLRequest(url: url)
        // Fetch playlists in full so rewritten URIs never mix with upstream byte offsets.
        upstream.httpMethod = head && url.pathExtension.lowercased() != "m3u8" ? "HEAD" : "GET"
        for (key, value) in playback.headers { upstream.setValue(value, forHTTPHeaderField: key) }
        upstream.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        if url.pathExtension.lowercased() != "m3u8", let range = request.range {
            upstream.setValue(range, forHTTPHeaderField: "Range")
        }
        let task = transport.dataTask(with: upstream)
        pumps[task.taskIdentifier] = Pump(connection, url, head: head)
        connection.stateUpdateHandler = { [weak self, weak task] state in
            if case .failed = state { task?.cancel(); self?.pumps.removeValue(forKey: task?.taskIdentifier ?? -1) }
            if case .cancelled = state { task?.cancel() }
        }
        task.resume()
    }
    private func reject(_ connection: NWConnection) {
        send(connection, Data("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), final: true)
    }
    private func send(_ connection: NWConnection, _ data: Data, final: Bool = false, completion: (() -> Void)? = nil) {
        connection.send(content: data, contentContext: .defaultMessage, isComplete: final, completion: .contentProcessed { error in
            if final || error != nil { connection.cancel() }
            completion?()
        })
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        guard let pump = pumps[dataTask.taskIdentifier], let http = response as? HTTPURLResponse,
              [200, 206].contains(http.statusCode), !stopped else { completionHandler(.cancel); return }
        let mime = (http.mimeType ?? "application/octet-stream").lowercased()
        if pump.url.pathExtension.lowercased() == "m3u8" || mime.contains("mpegurl") {
            guard http.statusCode == 200 else { completionHandler(.cancel); return }
            pump.playlist = Data()
        } else {
            var headers = "HTTP/1.1 \(http.statusCode) OK\r\nContent-Type: \(mime)\r\nCache-Control: no-store\r\nConnection: close\r\n"
            for key in ["Content-Range", "Accept-Ranges"] {
                if let value = http.value(forHTTPHeaderField: key), !value.contains("\r"), !value.contains("\n") { headers += "\(key): \(value)\r\n" }
            }
            if http.expectedContentLength >= 0 { headers += "Content-Length: \(http.expectedContentLength)\r\n" }
            else if !pump.head { pump.chunked = true; headers += "Transfer-Encoding: chunked\r\n" }
            headers += "\r\n"
            send(pump.connection, Data(headers.utf8))
        }
        completionHandler(.allow)
    }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard let pump = pumps[dataTask.taskIdentifier], !stopped else { dataTask.cancel(); return }
        if pump.playlist != nil {
            guard pump.playlist!.count + data.count <= 1_048_576 else { dataTask.cancel(); return }
            pump.playlist!.append(data)
        } else if !pump.head {
            dataTask.suspend()
            var payload = data
            if pump.chunked {
                payload = Data(String(data.count, radix: 16).utf8); payload.append(Data("\r\n".utf8)); payload.append(data); payload.append(Data("\r\n".utf8))
            }
            send(pump.connection, payload) { dataTask.resume() }
        }
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let pump = pumps.removeValue(forKey: task.taskIdentifier) else { return }
        guard error == nil, !stopped else { pump.connection.cancel(); return }
        if let data = pump.playlist {
            guard let playlist = String(data: data, encoding: .utf8), let rewritten = HLSPlaylist.rewrite(playlist, source: pump.url, map: { self.localURL($0.absoluteString)?.absoluteString }) else { pump.connection.cancel(); return }
            let body = Data(rewritten.utf8)
            var response = Data("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: \(body.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".utf8)
            if !pump.head { response.append(body) }
            send(pump.connection, response, final: true)
        } else { send(pump.connection, pump.chunked && !pump.head ? Data("0\r\n\r\n".utf8) : Data(), final: true) }
    }
}
