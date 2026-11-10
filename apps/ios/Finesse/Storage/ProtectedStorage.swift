import Foundation
import Security
import FinesseCore

// All items are device-local and unavailable until the first unlock after a reboot.
// Access failures are not treated as a missing session or permission to replace it.
final class AppleKeychain {
    private let service: String
    init(service: String = "dev.finesse.ios") { self.service = service }

    private func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service, kSecAttrAccount as String: account,
         kSecAttrSynchronizable as String: false]
    }
    func read(_ account: String) throws -> Data? {
        var request = query(account)
        request[kSecReturnData as String] = true
        request[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: CFTypeRef?
        let status = SecItemCopyMatching(request as CFDictionary, &result)
        if status == errSecItemNotFound { return nil }
        guard status == errSecSuccess, let data = result as? Data else { throw StorageFault.keychain(status) }
        return data
    }
    func save(_ data: Data, account: String) throws {
        let attributes: [String: Any] = [kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        var status = SecItemUpdate(query(account) as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            status = SecItemAdd(query(account).merging(attributes) { _, value in value } as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw StorageFault.keychain(status) }
    }
    func remove(_ account: String) throws {
        let status = SecItemDelete(query(account) as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else { throw StorageFault.keychain(status) }
    }
}

enum StorageFault: Error { case keychain(OSStatus), invalidData, database }

final class AppleSessions: NSObject, SessionPersistence {
    private let keychain: AppleKeychain
    init(keychain: AppleKeychain) { self.keychain = keychain }
    func read() throws -> Session? {
        guard let data = try keychain.read("connection") else { return nil }
        guard data.count <= Int(SessionCodec.shared.maxEncodedBytes), let encoded = String(data: data, encoding: .utf8) else { throw StorageFault.invalidData }
        return try SessionCodec.shared.decode(encoded: encoded)
    }
    func save(session: Session) throws {
        let encoded = try SessionCodec.shared.encode(session: session)
        try keychain.save(Data(encoded.utf8), account: "connection")
    }
    // Kotlin 2.2.20's actual Objective-C export names this requirement clear_().
    func clear_() throws { try keychain.remove("connection") }
}

final class AppleSettings: NSObject, ClientSettings {
    private let keychain: AppleKeychain
    private let lock = NSLock()
    init(keychain: AppleKeychain) { self.keychain = keychain }
    func deviceId() throws -> String {
        lock.lock(); defer { lock.unlock() }
        if let data = try keychain.read("device") {
            guard let id = String(data: data, encoding: .utf8), UUID(uuidString: id) != nil else { throw StorageFault.invalidData }
            return id
        }
        let id = UUID().uuidString
        try keychain.save(Data(id.utf8), account: "device")
        return id
    }
    private func autoplayKey(_ session: Session) -> String {
        "autoplay:" + MetadataPolicy.shared.profileKey(session: session)
    }
    func autoplay(session: Session) throws -> Bool {
        guard let data = try keychain.read(autoplayKey(session)) else { return false }
        guard data == Data([0]) || data == Data([1]) else { throw StorageFault.invalidData }
        return data == Data([1])
    }
    func setAutoplay(session: Session, enabled: Bool) throws {
        try keychain.save(Data([enabled ? 1 : 0]), account: autoplayKey(session))
    }
}
