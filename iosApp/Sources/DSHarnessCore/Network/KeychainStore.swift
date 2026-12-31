import Foundation
import Security

public protocol SecretStorage: Sendable {
    func save(secret: String, account: String) throws
    func load(account: String) -> String?
    func delete(account: String)
}

/// Hardware-backed Apple Keychain store for API keys and Desktop DSH credentials.
/// - On real signed iOS hardware: writes directly to Apple Keychain and verifies immediate readback;
///   falls back to an app-sandbox `.completeFileProtection` file only if Keychain returns an entitlement/error status.
/// - On iOS Simulator (unsigned / ad-hoc builds where Keychain entitlements are unreliable):
///   persists atomically inside the app sandbox (`Application Support/DSHarnessGoSecrets`) with a synchronized memory cache
///   so API keys, login tokens, and pairing credentials survive cold restarts 100% reliably.
public final class AppleKeychainStore: SecretStorage, @unchecked Sendable {
    private let service: String
    private static let legacyService = "io.github.hakunm.deepseekharness.ios"
    private let lock = NSLock()
    private var memoryCache: [String: String] = [:]

    public init(service: String = "top.dsharnessgo.ios") {
        self.service = service
        var merged = Self.readSandboxMap(service: Self.legacyService)
        for (k, v) in Self.readSandboxMap(service: service) {
            merged[k] = v
        }
        self.memoryCache = merged
        #if !targetEnvironment(simulator)
        // Auto-migrate sandbox fallback secrets into Apple Keychain when missing in Keychain;
        // never overwrite a newer Keychain value with a stale sandbox copy.
        for (account, secret) in merged where !secret.isEmpty {
            if let existing = loadKeychainOnly(account: account), !existing.isEmpty {
                memoryCache[account] = existing
                removeSandbox(account: account, service: service)
                if service != Self.legacyService {
                    removeSandbox(account: account, service: Self.legacyService)
                }
            } else {
                try? save(secret: secret, account: account)
            }
        }
        #endif
    }

    public func save(secret: String, account: String) throws {
        #if targetEnvironment(simulator)
        try saveSandbox(secret: secret, account: account)
        saveSimulatorDefaults(secret: secret, account: account)
        #else
        let data = Data(secret.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        SecItemDelete(query as CFDictionary)
        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        let status = SecItemAdd(addQuery as CFDictionary, nil)
        if status == errSecSuccess, loadKeychainOnly(account: account) == secret {
            lock.withLock { memoryCache[account] = secret }
            removeSandbox(account: account, service: service)
            if service != Self.legacyService {
                removeSandbox(account: account, service: Self.legacyService)
            }
            return
        }
        // Any Keychain error (e.g. -34018 unsigned ad-hoc build) or failed readback: persist safely in sandbox file.
        try saveSandbox(secret: secret, account: account)
        #endif
    }

    public func load(account: String) -> String? {
        lock.lock()
        if let cached = memoryCache[account], !cached.isEmpty {
            lock.unlock()
            return cached
        }
        lock.unlock()

        #if !targetEnvironment(simulator)
        if let kc = loadKeychainOnly(account: account, serviceOverride: service), !kc.isEmpty {
            lock.lock()
            memoryCache[account] = kc
            lock.unlock()
            return kc
        }
        if service != Self.legacyService,
           let legacyKc = loadKeychainOnly(account: account, serviceOverride: Self.legacyService),
           !legacyKc.isEmpty {
            try? save(secret: legacyKc, account: account)
            return legacyKc
        }
        #endif

        if let disk = loadSandbox(account: account), !disk.isEmpty {
            #if !targetEnvironment(simulator)
            try? save(secret: disk, account: account)
            #endif
            lock.lock()
            memoryCache[account] = disk
            lock.unlock()
            return disk
        }
        #if targetEnvironment(simulator)
        if let udVal = loadSimulatorDefaults(account: account), !udVal.isEmpty {
            lock.lock()
            memoryCache[account] = udVal
            lock.unlock()
            return udVal
        }
        #endif
        return nil
    }

    public func delete(account: String) {
        lock.lock()
        memoryCache.removeValue(forKey: account)
        lock.unlock()

        for name in Set([service, Self.legacyService]) {
            #if !targetEnvironment(simulator)
            let query: [String: Any] = [
                kSecClass as String: kSecClassGenericPassword,
                kSecAttrService as String: name,
                kSecAttrAccount as String: account,
            ]
            SecItemDelete(query as CFDictionary)
            #else
            removeSimulatorDefaults(account: account, simDefaultsKey: name + ".sim.secrets.v1")
            #endif
            removeSandbox(account: account, service: name)
        }
    }

    // MARK: - Keychain Helper (Real Hardware)

    #if !targetEnvironment(simulator)
    private func loadKeychainOnly(account: String, serviceOverride: String? = nil) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: serviceOverride ?? service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }
    #endif

    // MARK: - Sandbox Fallback Store

    private static func sandboxURL(service: String) -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = base.appendingPathComponent("DSHarnessGoSecrets", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("\(service).secrets.json")
    }

    private static func readSandboxMap(service: String) -> [String: String] {
        guard let data = try? Data(contentsOf: sandboxURL(service: service)),
              let map = try? JSONDecoder().decode([String: String].self, from: data) else {
            return [:]
        }
        return map
    }

    private func writeSandboxMap(_ map: [String: String], service: String) throws {
        let data = try JSONEncoder().encode(map)
        var url = Self.sandboxURL(service: service)
        var directory = url.deletingLastPathComponent()
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try directory.setResourceValues(values)
        #if targetEnvironment(simulator)
        try data.write(to: url, options: [.atomic])
        #else
        try data.write(to: url, options: [.atomic, .completeFileProtection])
        #endif
        try url.setResourceValues(values)
        try FileManager.default.setAttributes([.posixPermissions: 0o600], ofItemAtPath: url.path)
    }

    private func saveSandbox(secret: String, account: String) throws {
        lock.lock()
        defer { lock.unlock() }
        var map = Self.readSandboxMap(service: service)
        map[account] = secret
        try writeSandboxMap(map, service: service)
        memoryCache[account] = secret
    }

    private func loadSandbox(account: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return Self.readSandboxMap(service: service)[account]
    }

    private func removeSandbox(account: String, service: String) {
        lock.lock()
        defer { lock.unlock() }
        var map = Self.readSandboxMap(service: service)
        let removed = map.removeValue(forKey: account) != nil
        if removed {
            do { try writeSandboxMap(map, service: service) }
            catch { NSLog("删除本地凭据失败 %@", error.localizedDescription) }
        }
    }

    #if targetEnvironment(simulator)
    private var simDefaultsKey: String { "\(service).sim.secrets.v1" }

    private func saveSimulatorDefaults(secret: String, account: String) {
        var map = (UserDefaults.standard.dictionary(forKey: simDefaultsKey) as? [String: String]) ?? [:]
        map[account] = secret
        UserDefaults.standard.set(map, forKey: simDefaultsKey)
    }

    private func loadSimulatorDefaults(account: String) -> String? {
        let map = UserDefaults.standard.dictionary(forKey: simDefaultsKey) as? [String: String]
        return map?[account]
    }

    private func removeSimulatorDefaults(account: String, simDefaultsKey: String) {
        var map = (UserDefaults.standard.dictionary(forKey: simDefaultsKey) as? [String: String]) ?? [:]
        guard map.removeValue(forKey: account) != nil else { return }
        UserDefaults.standard.set(map, forKey: simDefaultsKey)
    }
    #endif
}

/// Thread-safe in-memory SecretStorage for unit tests and previews.
public final class InMemorySecretStore: SecretStorage, @unchecked Sendable {
    private let lock = NSLock()
    private var dict: [String: String] = [:]

    public init() {}

    public func save(secret: String, account: String) throws {
        lock.lock()
        defer { lock.unlock() }
        dict[account] = secret
    }

    public func load(account: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return dict[account]
    }

    public func delete(account: String) {
        lock.lock()
        defer { lock.unlock() }
        dict.removeValue(forKey: account)
    }
}
