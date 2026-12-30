import Foundation
import Security

/// Almacenamiento seguro de sesión en Keychain (equivalente a EncryptedSharedPreferences en Android).
final class TokenStorage: @unchecked Sendable {
    static let shared = TokenStorage()
    private let service = "com.coreinsight.drone.auth"
    private let lock = NSLock()
    /// Último error de Keychain (OSStatus) si una escritura falló; nil si todo OK.
    private(set) var lastWriteError: OSStatus?

    private enum Key: String {
        case accessToken, refreshToken, expiresAt, userId, userEmail, userRole
    }

    var accessToken: String? { get { read(.accessToken) } set { write(.accessToken, newValue) } }
    var refreshToken: String? { get { read(.refreshToken) } set { write(.refreshToken, newValue) } }
    var userId: String? { get { read(.userId) } set { write(.userId, newValue) } }
    var userEmail: String? { get { read(.userEmail) } set { write(.userEmail, newValue) } }
    var userRole: String? { get { read(.userRole) } set { write(.userRole, newValue) } }
    var expiresAt: Int64 {
        get { read(.expiresAt).flatMap { Int64($0) } ?? 0 }
        set { write(.expiresAt, String(newValue)) }
    }

    func hasValidToken() -> Bool {
        accessToken != nil && Int64(Date().timeIntervalSince1970) < expiresAt
    }

    /// Hay sesión guardada de un login previo, sin importar expiración.
    func hasStoredSession() -> Bool { accessToken != nil && userId != nil }

    func clear() {
        lock.lock(); defer { lock.unlock() }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service
        ]
        SecItemDelete(query as CFDictionary)
    }

    private func read(_ key: Key) -> String? {
        lock.lock(); defer { lock.unlock() }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var result: AnyObject?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private func write(_ key: Key, _ value: String?) {
        lock.lock(); defer { lock.unlock() }
        let base: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key.rawValue
        ]
        SecItemDelete(base as CFDictionary)
        guard let value, let data = value.data(using: .utf8) else { return }
        var item = base
        item[kSecValueData as String] = data
        item[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        let status = SecItemAdd(item as CFDictionary, nil)
        if status != errSecSuccess { lastWriteError = status }
    }
}
