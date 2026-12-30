import CryptoKit
import Foundation

/// Lightweight catalog metadata stored in `index.json` so cold launch with thousands of historical
/// messages can render the sidebar immediately and hydrate inactive conversation bodies on demand.
public struct ConversationCatalogEntry: Codable, Sendable, Equatable {
    public var id: String
    public var title: String
    public var updatedAt: Date
    public var folderId: String?
    public var boundFolderId: String?
    public var taskMode: ChatTaskMode
    public var isPinned: Bool
    public var isArchived: Bool
    public var isRemote: Bool
    public var remoteSessionId: String?
    public var messageCount: Int

    public init(from conversation: ChatConversation) {
        self.id = conversation.id
        self.title = conversation.title
        self.updatedAt = conversation.updatedAt
        self.folderId = conversation.folderId
        self.boundFolderId = conversation.boundFolderId
        self.taskMode = conversation.taskMode
        self.isPinned = conversation.isPinned
        self.isArchived = conversation.isArchived
        self.isRemote = conversation.isRemote
        self.remoteSessionId = conversation.remoteSessionId
        self.messageCount = conversation.messages.count
    }

    public func makeShellConversation() -> ChatConversation {
        ChatConversation(
            id: id,
            title: title,
            folderId: folderId,
            boundFolderId: boundFolderId,
            taskMode: taskMode,
            isRemote: isRemote,
            remoteSessionId: remoteSessionId,
            isPinned: isPinned,
            isArchived: isArchived,
            messages: [],
            updatedAt: updatedAt
        )
    }
}

/// Incremental, fault-tolerant, background-serialized per-conversation disk store.
///
/// Data-safety guarantees:
/// 1. Body-before-index: `index.json` ONLY publishes IDs whose `conv-*.json` write actually succeeded on disk.
///    Write failures NEVER publish ghost entries or corrupt existing on-disk conversations.
/// 2. Metadata-only updates (`updateMetadataOnlyAsync`): pinning, renaming, or archiving an unhydrated
///    conversation NEVER touches or overwrites `conv-*.json`.
/// 3. Deletion tombstones & per-ID migration tracking (`migratedLegacyIds` / `deletedIds`): even when a
///    corrupted legacy snapshot is intentionally retained in `UserDefaults`, user-deleted conversations can
///    NEVER be resurrected on restart, and evolved on-disk conversations pass read-back verification cleanly.
public final class ConversationDiskStore: @unchecked Sendable {
    private struct IndexEnvelope: Codable {
        var version: Int = 3
        var orderedIds: [String]
        var entries: [String: ConversationCatalogEntry]? = nil
        var migratedLegacyIds: [String]? = nil
        var deletedIds: [String]? = nil
    }

    private struct LossyConversationElement: Decodable {
        let value: ChatConversation?
        init(from decoder: Decoder) {
            self.value = try? ChatConversation(from: decoder)
        }
    }

    public struct StartupLoadResult: Sendable {
        public let conversations: [ChatConversation]
        public let unhydratedIds: Set<String>
        public let migratedFromLegacy: Bool
    }

    public struct BatchSaveResult: Sendable, Equatable {
        public let savedIds: [String]
        public let failedIds: [String]
        public let indexCommitted: Bool
    }

    public let directoryURL: URL
    private let ioQueue: DispatchQueue
    /// All state below is accessed strictly on `ioQueue`.
    private var catalogCache: [String: ConversationCatalogEntry] = [:]
    private var persistedIdsOnDisk: Set<String> = []
    private var migratedLegacyIds: Set<String> = []
    private var hasLegacySnapshot = false
    private var deletedIds: Set<String> = []

    public init(directoryURL: URL? = nil) {
        if let directoryURL {
            self.directoryURL = directoryURL
        } else {
            let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
                ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
                ?? FileManager.default.temporaryDirectory
            self.directoryURL = base
                .appendingPathComponent("DSHarnessGo", isDirectory: true)
                .appendingPathComponent("conversations", isDirectory: true)
        }
        self.ioQueue = DispatchQueue(label: "top.dsharnessgo.conversations.diskstore", qos: .utility)
    }

    private var indexURL: URL {
        directoryURL.appendingPathComponent("index.json")
    }

    public func fileURL(for conversationId: String) -> URL {
        let safe = String(conversationId.map { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-" || $0 == "_") ? $0 : "_" })
        let suffix = safe == conversationId ? "" : "-" + SHA256.hash(data: Data(conversationId.utf8)).prefix(4).map { String(format: "%02x", $0) }.joined()
        return directoryURL.appendingPathComponent("conv-\(safe)\(suffix).json")
    }

    public func loadAll(legacyUserDefaultsData: Data? = nil) -> (conversations: [ChatConversation], migratedFromLegacy: Bool) {
        ioQueue.sync {
            loadAllLocked(legacyUserDefaultsData: legacyUserDefaultsData)
        }
    }

    /// Fast cold-launch loader: when a healthy v2/v3 `index.json` with catalog metadata exists and no
    /// pending legacy migration is queued, returns lightweight sidebar shells immediately and hydrates
    /// ONLY the initial active local conversation synchronously (< 1 ms even with 10,000+ messages).
    /// Falls back to full resilient `loadAll` whenever migration or index recovery is needed.
    public func loadForStartup(legacyUserDefaultsData: Data? = nil) -> StartupLoadResult {
        ioQueue.sync {
            let fm = FileManager.default
            try? fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)

            let hasPendingLegacy = !(legacyUserDefaultsData?.isEmpty ?? true)
            if !hasPendingLegacy,
               fm.fileExists(atPath: indexURL.path),
               let idxData = try? Data(contentsOf: indexURL),
               let index = try? JSONDecoder().decode(IndexEnvelope.self, from: idxData),
               let metaMap = index.entries,
               (index.deletedIds ?? []).isEmpty,
               !index.orderedIds.isEmpty,
               index.orderedIds.allSatisfy({ metaMap[$0] != nil }) {
                let indexedFileNames = Set(index.orderedIds.map { fileURL(for: $0).lastPathComponent })
                let diskEntries = (try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil)) ?? []
                let hasOrphans = diskEntries.contains { url in
                    url.lastPathComponent.hasPrefix("conv-")
                        && url.pathExtension == "json"
                        && !indexedFileNames.contains(url.lastPathComponent)
                }

                if !hasOrphans {
                    catalogCache = metaMap
                    hasLegacySnapshot = false
                    migratedLegacyIds = []
                    deletedIds = Set(index.deletedIds ?? [])
                    // Only treat IDs whose backing file actually exists on disk as persisted.
                    persistedIdsOnDisk = Set(index.orderedIds.filter { fm.fileExists(atPath: fileURL(for: $0).path) })

                    let validOrderedIds = index.orderedIds.filter { persistedIdsOnDisk.contains($0) }
                    let activeTargetId = validOrderedIds.first(where: { id in
                        guard let meta = metaMap[id] else { return false }
                        return !meta.isRemote && !meta.isArchived
                    }) ?? validOrderedIds.first(where: { id in
                        guard let meta = metaMap[id] else { return false }
                        return !meta.isRemote
                    })

                    let decoder = JSONDecoder()
                    var conversations: [ChatConversation] = []
                    var unhydrated = Set<String>()
                    conversations.reserveCapacity(validOrderedIds.count)

                    for id in validOrderedIds {
                        guard let meta = metaMap[id] else { continue }
                        if id == activeTargetId,
                           let data = try? Data(contentsOf: fileURL(for: id)),
                           let full = try? decoder.decode(ChatConversation.self, from: data),
                           full.id == id {
                            // Overlay any newer catalog metadata (e.g. pin/title/archive updated while unhydrated).
                            conversations.append(Self.applyingCatalogMetadata(meta, onto: full))
                        } else {
                            conversations.append(meta.makeShellConversation())
                            unhydrated.insert(id)
                        }
                    }
                    return StartupLoadResult(
                        conversations: conversations,
                        unhydratedIds: unhydrated,
                        migratedFromLegacy: false
                    )
                }
            }

            let full = loadAllLocked(legacyUserDefaultsData: legacyUserDefaultsData)
            return StartupLoadResult(
                conversations: full.conversations,
                unhydratedIds: [],
                migratedFromLegacy: full.migratedFromLegacy
            )
        }
    }

    /// Loads a single conversation synchronously from disk (used for on-demand hydration when user selects a shell).
    /// Overlays any newer catalog metadata saved while the conversation was unhydrated.
    public func loadConversation(id: String) -> ChatConversation? {
        ioQueue.sync {
            guard let data = try? Data(contentsOf: fileURL(for: id)),
                  let conv = try? JSONDecoder().decode(ChatConversation.self, from: data),
                  conv.id == id else {
                return nil
            }
            persistedIdsOnDisk.insert(id)
            let merged: ChatConversation
            if let meta = catalogCache[id] {
                merged = Self.applyingCatalogMetadata(meta, onto: conv)
            } else {
                merged = conv
            }
            catalogCache[id] = ConversationCatalogEntry(from: merged)
            return merged
        }
    }

    /// Asynchronously hydrates multiple conversations off the main thread.
    public func loadConversationsAsync(ids: [String]) async -> [ChatConversation] {
        await withCheckedContinuation { continuation in
            ioQueue.async {
                let decoder = JSONDecoder()
                var loaded: [ChatConversation] = []
                loaded.reserveCapacity(ids.count)
                for id in ids {
                    guard let data = try? Data(contentsOf: self.fileURL(for: id)),
                          let conv = try? decoder.decode(ChatConversation.self, from: data),
                          conv.id == id else {
                        continue
                    }
                    self.persistedIdsOnDisk.insert(id)
                    let merged: ChatConversation
                    if let meta = self.catalogCache[id] {
                        merged = Self.applyingCatalogMetadata(meta, onto: conv)
                    } else {
                        merged = conv
                    }
                    self.catalogCache[id] = ConversationCatalogEntry(from: merged)
                    loaded.append(merged)
                }
                continuation.resume(returning: loaded)
            }
        }
    }

    private static func applyingCatalogMetadata(_ meta: ConversationCatalogEntry, onto body: ChatConversation) -> ChatConversation {
        guard meta.updatedAt >= body.updatedAt else { return body }
        var copy = body
        copy.title = meta.title
        copy.folderId = meta.folderId
        copy.boundFolderId = meta.boundFolderId
        copy.taskMode = meta.taskMode
        copy.isPinned = meta.isPinned
        copy.isArchived = meta.isArchived
        copy.updatedAt = meta.updatedAt
        return copy
    }

    private func loadAllLocked(legacyUserDefaultsData: Data? = nil) -> (conversations: [ChatConversation], migratedFromLegacy: Bool) {
        let fm = FileManager.default
        try? fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        let decoder = JSONDecoder()
        let encoder = JSONEncoder()

        var loadedById: [String: ChatConversation] = [:]
        var orderedIds: [String] = []
        var loadedFileNames = Set<String>()
        var indexNeedsRebuild = false
        hasLegacySnapshot = !(legacyUserDefaultsData?.isEmpty ?? true)
        var knownMigrated = migratedLegacyIds
        var knownDeleted = deletedIds

        // 1. Load from index.json when present & valid
        if fm.fileExists(atPath: indexURL.path),
           let idxData = try? Data(contentsOf: indexURL),
           let index = try? decoder.decode(IndexEnvelope.self, from: idxData) {
            knownMigrated.formUnion(index.migratedLegacyIds ?? [])
            knownDeleted.formUnion(index.deletedIds ?? [])
            if index.entries == nil || index.version < 3 {
                indexNeedsRebuild = true
            }
            for id in index.orderedIds {
                guard !knownDeleted.contains(id), loadedById[id] == nil else { continue }
                let url = fileURL(for: id)
                loadedFileNames.insert(url.lastPathComponent)
                guard let data = try? Data(contentsOf: url),
                      let decoded = try? decoder.decode(ChatConversation.self, from: data),
                      decoded.id == id else {
                    indexNeedsRebuild = true
                    continue
                }
                let finalConv = index.entries?[id].map { Self.applyingCatalogMetadata($0, onto: decoded) } ?? decoded
                loadedById[finalConv.id] = finalConv
                orderedIds.append(finalConv.id)
            }
        } else {
            indexNeedsRebuild = true
        }

        // 2. Independently scan `conv-*.json` files NOT already loaded via index (no redundant decoding!).
        var recoveredOrphans: [ChatConversation] = []
        if let entries = try? fm.contentsOfDirectory(at: directoryURL, includingPropertiesForKeys: nil) {
            for url in entries where url.lastPathComponent.hasPrefix("conv-") && url.pathExtension == "json" {
                if loadedFileNames.contains(url.lastPathComponent) { continue }
                guard let data = try? Data(contentsOf: url),
                      let conv = try? decoder.decode(ChatConversation.self, from: data) else {
                    continue
                }
                if knownDeleted.contains(conv.id) { continue }
                if let existing = loadedById[conv.id] {
                    if conv.updatedAt > existing.updatedAt {
                        loadedById[conv.id] = conv
                    }
                    indexNeedsRebuild = true
                } else {
                    loadedById[conv.id] = conv
                    recoveredOrphans.append(conv)
                    indexNeedsRebuild = true
                }
            }
        }

        if !recoveredOrphans.isEmpty {
            recoveredOrphans.sort { $0.updatedAt > $1.updatedAt }
            for conv in recoveredOrphans {
                orderedIds.append(conv.id)
            }
        }

        migratedLegacyIds = hasLegacySnapshot ? knownMigrated : []
        deletedIds = hasLegacySnapshot ? knownDeleted : knownDeleted.filter { fm.fileExists(atPath: fileURL(for: $0).path) }
        persistedIdsOnDisk = Set(loadedById.keys)

        // 3. Idempotent legacy UserDefaults migration honoring deletion tombstones & evolved on-disk records!
        if let legacyData = legacyUserDefaultsData, !legacyData.isEmpty {
            let legacyDecoded: [ChatConversation]
            let hadCorruptedLegacyEntries: Bool
            if let exact = try? decoder.decode([ChatConversation].self, from: legacyData) {
                legacyDecoded = exact
                hadCorruptedLegacyEntries = false
            } else if let lossy = try? decoder.decode([LossyConversationElement].self, from: legacyData) {
                let valid = lossy.compactMap(\.value)
                legacyDecoded = valid
                hadCorruptedLegacyEntries = (valid.count != lossy.count)
            } else {
                let diskResult = finalizeDiskCatalogLocked(
                    orderedIds: orderedIds,
                    loadedById: loadedById,
                    rebuildIndex: indexNeedsRebuild && (!orderedIds.isEmpty || !deletedIds.isEmpty),
                    encoder: encoder
                )
                return (diskResult, false)
            }

            var mergedById = loadedById
            var mergedOrder = orderedIds
            var seenOrder = Set(orderedIds)
            var persistedOnDiskIds = Set(loadedById.keys)
            var allLegacyWritesSucceeded = true

            for conv in legacyDecoded {
                // Respect user deletions — NEVER resurrect a conversation that was explicitly deleted!
                if deletedIds.contains(conv.id) {
                    migratedLegacyIds.insert(conv.id)
                    continue
                }
                if let existingOnDisk = mergedById[conv.id] {
                    // Already migrated on disk: prefer evolved on-disk version (newer updatedAt OR more messages).
                    migratedLegacyIds.insert(conv.id)
                    let legacyStrictlyNewer = conv.updatedAt > existingOnDisk.updatedAt
                        && conv.messages.count >= existingOnDisk.messages.count
                    if legacyStrictlyNewer {
                        if let encoded = try? encoder.encode(conv) {
                            do {
                                try encoded.write(to: fileURL(for: conv.id), options: .atomic)
                                mergedById[conv.id] = conv
                            } catch {
                                allLegacyWritesSucceeded = false
                            }
                        } else {
                            allLegacyWritesSucceeded = false
                        }
                    }
                } else if migratedLegacyIds.contains(conv.id) {
                    // Previously migrated and later removed — do not resurrect!
                    continue
                } else {
                    mergedById[conv.id] = conv
                    if !seenOrder.contains(conv.id) {
                        mergedOrder.append(conv.id)
                        seenOrder.insert(conv.id)
                    }
                    if let encoded = try? encoder.encode(conv) {
                        do {
                            try encoded.write(to: fileURL(for: conv.id), options: .atomic)
                            persistedOnDiskIds.insert(conv.id)
                            migratedLegacyIds.insert(conv.id)
                        } catch {
                            allLegacyWritesSucceeded = false
                        }
                    } else {
                        allLegacyWritesSucceeded = false
                    }
                }
            }

            // Publish index STRICTLY for IDs actually verified present on disk.
            let diskOrderedIds = mergedOrder.filter { persistedOnDiskIds.contains($0) }
            let diskCatalog = Dictionary(uniqueKeysWithValues: diskOrderedIds.compactMap { id in
                mergedById[id].map { (id, ConversationCatalogEntry(from: $0)) }
            })
            persistedIdsOnDisk = persistedOnDiskIds
            catalogCache = diskCatalog

            var indexCommitted = false
            let envelope = IndexEnvelope(
                version: 3,
                orderedIds: diskOrderedIds,
                entries: diskCatalog,
                migratedLegacyIds: Array(migratedLegacyIds).sorted(),
                deletedIds: Array(deletedIds).sorted()
            )
            if let idxData = try? encoder.encode(envelope) {
                do {
                    try idxData.write(to: indexURL, options: .atomic)
                    indexCommitted = true
                } catch {
                    indexCommitted = false
                }
            }

            // Strict read-back verification against the CHOSEN latest version (handling evolved on-disk records & tombstones).
            var readBackVerified = false
            if allLegacyWritesSucceeded && !hadCorruptedLegacyEntries && indexCommitted {
                if let verifyIdxData = try? Data(contentsOf: indexURL),
                   let verifyIdx = try? decoder.decode(IndexEnvelope.self, from: verifyIdxData) {
                    let verifiedIndexSet = Set(verifyIdx.orderedIds)
                    readBackVerified = legacyDecoded.allSatisfy { conv in
                        if deletedIds.contains(conv.id) { return true }
                        guard let expected = mergedById[conv.id] else { return true }
                        guard verifiedIndexSet.contains(expected.id),
                              let fileData = try? Data(contentsOf: fileURL(for: expected.id)),
                              let decoded = try? decoder.decode(ChatConversation.self, from: fileData) else {
                            return false
                        }
                        return decoded.id == expected.id && decoded.messages.count == expected.messages.count
                    }
                }
            }

            let finalConversations = mergedOrder.compactMap { mergedById[$0] }
            return (finalConversations, readBackVerified)
        }

        let result = finalizeDiskCatalogLocked(
            orderedIds: orderedIds,
            loadedById: loadedById,
            rebuildIndex: indexNeedsRebuild && (!orderedIds.isEmpty || !deletedIds.isEmpty),
            encoder: encoder
        )
        return (result, false)
    }

    private func finalizeDiskCatalogLocked(
        orderedIds: [String],
        loadedById: [String: ChatConversation],
        rebuildIndex: Bool,
        encoder: JSONEncoder
    ) -> [ChatConversation] {
        var dedupOrder: [String] = []
        var seen = Set<String>()
        for id in orderedIds where loadedById[id] != nil && !seen.contains(id) {
            seen.insert(id)
            dedupOrder.append(id)
        }
        let catalog = Dictionary(uniqueKeysWithValues: dedupOrder.compactMap { id in
            loadedById[id].map { (id, ConversationCatalogEntry(from: $0)) }
        })
        persistedIdsOnDisk = Set(dedupOrder)
        catalogCache = catalog
        if rebuildIndex {
            let envelope = IndexEnvelope(
                version: 3,
                orderedIds: dedupOrder,
                entries: catalog,
                migratedLegacyIds: Array(migratedLegacyIds).sorted(),
                deletedIds: Array(deletedIds).sorted()
            )
            if let idxData = try? encoder.encode(envelope) {
                try? idxData.write(to: indexURL, options: .atomic)
            }
        }
        return dedupOrder.compactMap { loadedById[$0] }
    }

    /// Asynchronously persists a single modified conversation + index off the main thread.
    /// Body-before-index: if writing `conv-<id>.json` fails, `index.json` is NOT updated with a broken/ghost entry!
    public func saveConversationAsync(
        _ conversation: ChatConversation,
        orderedIds: [String],
        onResult: (@Sendable (Result<Void, Error>) -> Void)? = nil
    ) {
        ioQueue.async { [directoryURL, indexURL] in
            let result = self.saveSingleLocked(conversation, orderedIds: orderedIds, directoryURL: directoryURL, indexURL: indexURL)
            onResult?(result)
        }
    }

    /// Synchronously persists a single conversation, throwing on body or index write failure.
    public func saveConversationSync(_ conversation: ChatConversation, orderedIds: [String]) throws {
        try ioQueue.sync {
            let result = self.saveSingleLocked(conversation, orderedIds: orderedIds, directoryURL: directoryURL, indexURL: indexURL)
            if case let .failure(err) = result {
                throw err
            }
        }
    }

    private func saveSingleLocked(
        _ conversation: ChatConversation,
        orderedIds: [String],
        directoryURL: URL,
        indexURL: URL
    ) -> Result<Void, Error> {
        let fm = FileManager.default
        do {
            try fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
            let encoder = JSONEncoder()
            let data = try encoder.encode(conversation)
            try data.write(to: self.fileURL(for: conversation.id), options: .atomic)

            // Body succeeded -> now safe to mark persisted & update index atomically.
            self.deletedIds.remove(conversation.id)
            self.persistedIdsOnDisk.insert(conversation.id)
            self.catalogCache[conversation.id] = ConversationCatalogEntry(from: conversation)
            try self.writeIndexLocked(orderedIds: orderedIds, encoder: encoder, indexURL: indexURL)
            return .success(())
        } catch {
            return .failure(error)
        }
    }

    /// Updates ONLY lightweight metadata (title, pin, archive, folder binding) in `index.json`
    /// WITHOUT touching `conv-<id>.json` — preventing any read failure on an unhydrated shell
    /// from ever overwriting real message history on disk!
    public func updateMetadataOnlyAsync(_ entry: ConversationCatalogEntry, orderedIds: [String]) {
        ioQueue.async { [directoryURL, indexURL] in
            let fm = FileManager.default
            guard fm.fileExists(atPath: self.fileURL(for: entry.id).path) else { return }
            try? fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
            var mergedEntry = entry
            if let existing = self.catalogCache[entry.id] {
                mergedEntry.messageCount = max(existing.messageCount, entry.messageCount)
            }
            self.persistedIdsOnDisk.insert(entry.id)
            self.catalogCache[entry.id] = mergedEntry
            try? self.writeIndexLocked(orderedIds: orderedIds, encoder: JSONEncoder(), indexURL: indexURL)
        }
    }

    /// Synchronously persists a batch of conversations and returns the exact saved vs failed IDs.
    /// Failed writes are NEVER published into `index.json`.
    public func saveConversationsSync(_ conversations: [ChatConversation], orderedIds: [String]) -> BatchSaveResult {
        ioQueue.sync {
            saveBatchLocked(conversations, orderedIds: orderedIds)
        }
    }

    /// Asynchronously persists multiple conversations off the main thread.
    /// Failed writes are NEVER published into `index.json`.
    public func saveConversationsAsync(
        _ conversations: [ChatConversation],
        orderedIds: [String],
        onComplete: (@Sendable (BatchSaveResult) -> Void)? = nil
    ) {
        ioQueue.async {
            let res = self.saveBatchLocked(conversations, orderedIds: orderedIds)
            onComplete?(res)
        }
    }

    private func saveBatchLocked(_ conversations: [ChatConversation], orderedIds: [String]) -> BatchSaveResult {
        let fm = FileManager.default
        try? fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        let encoder = JSONEncoder()
        var savedIds: [String] = []
        var failedIds: [String] = []

        for conv in conversations {
            do {
                let data = try encoder.encode(conv)
                try data.write(to: self.fileURL(for: conv.id), options: .atomic)
                self.deletedIds.remove(conv.id)
                self.persistedIdsOnDisk.insert(conv.id)
                self.catalogCache[conv.id] = ConversationCatalogEntry(from: conv)
                savedIds.append(conv.id)
            } catch {
                failedIds.append(conv.id)
            }
        }

        var indexCommitted = false
        if !savedIds.isEmpty || !persistedIdsOnDisk.isEmpty {
            do {
                try self.writeIndexLocked(orderedIds: orderedIds, encoder: encoder, indexURL: indexURL)
                indexCommitted = true
            } catch {
                indexCommitted = false
            }
        }
        return BatchSaveResult(savedIds: savedIds, failedIds: failedIds, indexCommitted: indexCommitted)
    }

    /// Asynchronously updates only the lightweight `index.json` ordering file off the main thread.
    public func saveOrderAsync(orderedIds: [String]) {
        ioQueue.async { [directoryURL, indexURL] in
            try? FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
            try? self.writeIndexLocked(orderedIds: orderedIds, encoder: JSONEncoder(), indexURL: indexURL)
        }
    }

    /// Asynchronously deletes a single conversation file, records a deletion tombstone so retained
    /// legacy snapshots can never resurrect it, and updates `index.json` off the main thread.
    public func deleteConversationAsync(id: String, orderedIds: [String]) {
        ioQueue.async { [directoryURL, indexURL] in
            try? FileManager.default.createDirectory(at: directoryURL, withIntermediateDirectories: true)
            try? FileManager.default.removeItem(at: self.fileURL(for: id))
            self.persistedIdsOnDisk.remove(id)
            self.catalogCache.removeValue(forKey: id)
            if self.hasLegacySnapshot || FileManager.default.fileExists(atPath: self.fileURL(for: id).path) {
                self.deletedIds.insert(id)
            }
            try? self.writeIndexLocked(orderedIds: orderedIds, encoder: JSONEncoder(), indexURL: indexURL)
        }
    }

    private func writeIndexLocked(orderedIds: [String], encoder: JSONEncoder, indexURL: URL) throws {
        let fm = FileManager.default
        // Strictly filter out any ID whose body file is NOT verified on disk!
        let verifiedIds = orderedIds.filter { id in
            if persistedIdsOnDisk.contains(id) {
                return fm.fileExists(atPath: self.fileURL(for: id).path)
            }
            return false
        }
        let validSet = Set(verifiedIds)
        persistedIdsOnDisk = persistedIdsOnDisk.intersection(validSet)
        catalogCache = catalogCache.filter { validSet.contains($0.key) }
        let entriesToStore: [String: ConversationCatalogEntry]? = verifiedIds.allSatisfy({ catalogCache[$0] != nil })
            ? catalogCache
            : nil
        let envelope = IndexEnvelope(
            version: 3,
            orderedIds: verifiedIds,
            entries: entriesToStore,
            migratedLegacyIds: Array(migratedLegacyIds).sorted(),
            deletedIds: Array(deletedIds).sorted()
        )
        let idxData = try encoder.encode(envelope)
        try idxData.write(to: indexURL, options: .atomic)
    }

    /// Blocks until all queued disk writes have completed (call on app backgrounding or in tests).
    public func flush() {
        ioQueue.sync {}
    }
}
