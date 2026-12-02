import Foundation
import SQLite3
import StarfishCore

// Only evictable, credential-free JSON summaries. Policy and identity are shared Kotlin.
final class AppleMetadata: NSObject, MetadataStorage {
    private let file: URL
    private let now: () -> Int64
    private let lock = NSLock()
    private var active: CacheLease?
    private var database: OpaquePointer?
    private let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)

    init(file: URL? = nil, now: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000) }) {
        self.file = file ?? FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Starfish/metadata.sqlite")
        self.now = now
    }
    deinit { if let database { sqlite3_close(database) } }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock(); defer { lock.unlock() }; return body()
    }
    private func current(_ lease: CacheLease) -> Bool { active?.scope == lease.scope && active?.token == lease.token }
    func activate(session: Session) -> CacheLease {
        locked {
            let lease = CacheLease(scope: MetadataPolicy.shared.scope(session: session), token: UUID().uuidString)
            active = lease
            return lease
        }
    }
    func invalidate(lease: CacheLease) { locked { if current(lease) { active = nil } } }

    private enum Value { case text(String), number(Int64) }
    private func open() throws -> OpaquePointer {
        if let database { return database }
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true,
            attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
        var handle: OpaquePointer?
        guard sqlite3_open_v2(file.path, &handle, SQLITE_OPEN_READWRITE | SQLITE_OPEN_CREATE | SQLITE_OPEN_FULLMUTEX, nil) == SQLITE_OK,
              let handle else { if let handle { sqlite3_close(handle) }; throw StorageFault.database }
        do {
            try run(handle, "CREATE TABLE IF NOT EXISTS metadata(scope TEXT NOT NULL,name TEXT NOT NULL,json TEXT NOT NULL,bytes INTEGER NOT NULL,saved_at INTEGER NOT NULL,accessed_at INTEGER NOT NULL,PRIMARY KEY(scope,name))")
            try run(handle, "CREATE INDEX IF NOT EXISTS metadata_lru ON metadata(accessed_at)")
            try FileManager.default.setAttributes([.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication], ofItemAtPath: file.path)
            database = handle
            return handle
        } catch { sqlite3_close(handle); throw error }
    }
    private func statement(_ db: OpaquePointer, _ sql: String, _ values: [Value]) throws -> OpaquePointer {
        var result: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &result, nil) == SQLITE_OK, let result else { throw StorageFault.database }
        do {
            for (index, value) in values.enumerated() {
                let status: Int32
                switch value {
                case .text(let text): status = text.withCString { sqlite3_bind_text(result, Int32(index + 1), $0, -1, transient) }
                case .number(let number): status = sqlite3_bind_int64(result, Int32(index + 1), number)
                }
                guard status == SQLITE_OK else { throw StorageFault.database }
            }
            return result
        } catch { sqlite3_finalize(result); throw error }
    }
    private func run(_ db: OpaquePointer, _ sql: String, _ values: [Value] = []) throws {
        let query = try statement(db, sql, values); defer { sqlite3_finalize(query) }
        guard sqlite3_step(query) == SQLITE_DONE else { throw StorageFault.database }
    }
    private func expire(_ db: OpaquePointer) throws {
        try run(db, "DELETE FROM metadata WHERE saved_at<? OR saved_at>?",
            [.number(now() - MetadataPolicy.shared.maxAgeMillis), .number(now() + 60_000)])
    }
    func read(lease: CacheLease, name: String) -> CachedMetadata? {
        locked {
            guard current(lease) else { return nil }
            do {
                let db = try open(); try expire(db)
                let query = try statement(db, "SELECT json,saved_at FROM metadata WHERE scope=? AND name=?", [.text(lease.scope), .text(name)])
                defer { sqlite3_finalize(query) }
                let status = sqlite3_step(query)
                guard status == SQLITE_ROW, let text = sqlite3_column_text(query, 0) else { return nil }
                let result = CachedMetadata(json: String(cString: text), savedAt: sqlite3_column_int64(query, 1))
                try run(db, "UPDATE metadata SET accessed_at=? WHERE scope=? AND name=?", [.number(now()), .text(lease.scope), .text(name)])
                return result
            } catch { return nil } // Optional cache failure never replaces a live-service result.
        }
    }
    func write(lease: CacheLease, name: String, json: String) {
        locked {
            guard current(lease) else { return }
            do {
                let db = try open()
                guard json.utf8.count <= Int(MetadataPolicy.shared.maxEntryBytes) else {
                    try run(db, "DELETE FROM metadata WHERE scope=? AND name=?", [.text(lease.scope), .text(name)]); return
                }
                try run(db, "BEGIN IMMEDIATE")
                do {
                    try run(db, "INSERT OR REPLACE INTO metadata VALUES(?,?,?,?,?,?)", [.text(lease.scope), .text(name), .text(json), .number(Int64(json.utf8.count)), .number(now()), .number(now())])
                    try expire(db)
                    while true {
                        let query = try statement(db, "SELECT COUNT(*),COALESCE(SUM(bytes),0) FROM metadata", [])
                        let status = sqlite3_step(query)
                        let over = status == SQLITE_ROW && (sqlite3_column_int64(query, 0) > Int64(MetadataPolicy.shared.maxEntries) || sqlite3_column_int64(query, 1) > Int64(MetadataPolicy.shared.maxBytes))
                        sqlite3_finalize(query)
                        guard status == SQLITE_ROW else { throw StorageFault.database }
                        if !over { break }
                        try run(db, "DELETE FROM metadata WHERE rowid=(SELECT rowid FROM metadata ORDER BY accessed_at,rowid LIMIT 1)")
                    }
                    try run(db, "COMMIT")
                } catch { try? run(db, "ROLLBACK"); throw error }
            } catch { /* Evictable cache writes are best effort. */ }
        }
    }
    func purge(lease: CacheLease) -> Bool {
        locked {
            if current(lease) { active = nil }
            do { try run(open(), "DELETE FROM metadata WHERE scope=?", [.text(lease.scope)]); return true }
            catch { return false }
        }
    }
}
