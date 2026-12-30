package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalSession
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File
import java.util.concurrent.Executors

@Serializable
data class ConversationCatalogEntry(
    val id: String,
    val title: String,
    val model: String = "",
    val workspace: String? = null,
    val taskMode: LocalTaskMode? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val customTitle: Boolean = false,
    val updatedAt: Long = 0L,
    val messageCount: Int = 0,
) {
    fun toShellSession(): LocalSession = LocalSession(
        id = id,
        title = title,
        model = model,
        workspace = workspace,
        messages = emptyList(),
        taskMode = taskMode,
        pinned = pinned,
        archived = archived,
        customTitle = customTitle,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(session: LocalSession, preserveMessageCount: Int? = null): ConversationCatalogEntry =
            ConversationCatalogEntry(
                id = session.id,
                title = session.title,
                model = session.model,
                workspace = session.workspace,
                taskMode = session.taskMode,
                pinned = session.pinned,
                archived = session.archived,
                customTitle = session.customTitle,
                updatedAt = session.updatedAt,
                messageCount = preserveMessageCount ?: session.messages.size,
            )
    }
}

@Serializable
data class ConversationDiskIndex(
    val schemaVersion: Int = 3,
    val orderedIds: List<String> = emptyList(),
    val entries: Map<String, ConversationCatalogEntry> = emptyMap(),
    val migratedLegacyIds: Set<String> = emptySet(),
    val deletedIds: Set<String> = emptySet(),
)

data class BatchSaveResult(
    val savedIds: Set<String>,
    val failedIds: Set<String>,
    val indexCommitted: Boolean,
)

data class StartupConversationLoad(
    val sessions: List<LocalSession>,
    val unhydratedIds: Set<String>,
    val activeSessionId: String?,
)

data class LegacyMigrationOutcome(
    val completed: Boolean,
    val migratedCount: Int,
    val failedCount: Int,
)

/**
 * Per-conversation atomic disk store mirroring iOS `ConversationDiskStore.swift` (Round-3 P0-1, P0-2, P1-1):
 * - Stores each conversation in `conv-<safeId>.json` + lightweight `index.json` (schema v3).
 * - Body-before-index: NEVER publishes an ID into `index.json` unless `conv-<safeId>.json` was written & fsynced cleanly.
 * - Lazy startup hydration + metadata-only updates so pinning/renaming/archiving an unhydrated session NEVER overwrites its disk messages.
 * - Corrupt/missing `index.json` auto-rebuilds by scanning `conv-*.json`.
 * - Lossy element-by-element legacy migration with deletion tombstones (`deletedIds`) & read-back verification against evolved on-disk records.
 */
class ConversationDiskStore(val rootDir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val ioExecutor = sharedExecutorFor(rootDir)
    private val indexFile: File get() = File(rootDir, "index.json")
    private val tombstonesFile: File get() = File(rootDir, "tombstones.json")

    @Volatile
    private var cachedIndex: ConversationDiskIndex? = null

    private companion object {
        private val executorsByRoot = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ExecutorService>()
        private fun sharedExecutorFor(root: File): java.util.concurrent.ExecutorService {
            val key = runCatching { root.canonicalPath }.getOrDefault(root.absolutePath)
            return executorsByRoot.computeIfAbsent(key) {
                Executors.newSingleThreadExecutor { r ->
                    Thread(r, "dsh-conv-disk").apply { isDaemon = true }
                }
            }
        }
    }

    private fun safeFileName(id: String): String {
        val isSimple = id.isNotEmpty() && id.length <= 96 && id.all {
            it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-'
        }
        if (isSimple) return "conv-$id.json"
        val cleaned = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(84).ifBlank { "session" }
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(8)
        return "conv-$cleaned-$hash.json"
    }

    fun conversationFile(id: String): File = File(rootDir, safeFileName(id))

    fun hasAnyStoredData(): Boolean {
        if (!rootDir.isDirectory) return false
        if (indexFile.isFile) return true
        return rootDir.listFiles { f -> f.isFile && f.name.startsWith("conv-") && f.name.endsWith(".json") }
            ?.isNotEmpty() == true
    }

    /** Loads lightweight catalog for fast startup, hydrating only the active session eagerly. */
    fun loadForStartup(preferredActiveId: String?): StartupConversationLoad = runSync {
        rootDir.mkdirs()
        val index = loadOrRebuildIndexLocked()
        val ordered = index.orderedIds.filter { id ->
            id !in index.deletedIds && (conversationFile(id).isFile || index.entries.containsKey(id))
        }
        val activeId = preferredActiveId?.takeIf { id ->
            id in ordered && index.entries[id]?.archived != true
        } ?: ordered.firstOrNull { id -> index.entries[id]?.archived != true }

        val sessions = mutableListOf<LocalSession>()
        val unhydrated = linkedSetOf<String>()

        for (id in ordered) {
            if (id == activeId) {
                val full = loadConversationLocked(id, index)
                if (full != null) {
                    sessions += full
                    continue
                }
            }
            val entry = index.entries[id]
            if (entry != null) {
                sessions += entry.toShellSession()
                unhydrated += id
            } else {
                val full = loadConversationLocked(id, index)
                if (full != null) {
                    sessions += full
                }
            }
        }
        StartupConversationLoad(
            sessions = sortSessions(sessions),
            unhydratedIds = unhydrated,
            activeSessionId = activeId,
        )
    }

    /** Reads full conversation body from disk and overlays newer catalog metadata. Returns null on failure. */
    fun loadConversation(id: String): LocalSession? = runSync {
        val index = loadOrRebuildIndexLocked()
        loadConversationLocked(id, index)
    }

    /** Saves a single conversation atomically (body first, then index). Returns true iff body + index succeeded. */
    fun saveConversationSync(session: LocalSession, orderedIdsHint: List<String>? = null): Boolean = runSync {
        saveConversationsLocked(listOf(session), orderedIdsHint).let {
            session.id in it.savedIds && it.indexCommitted
        }
    }

    fun saveConversationAsync(session: LocalSession, orderedIdsHint: List<String>? = null) {
        ioExecutor.execute {
            runCatching { saveConversationsLocked(listOf(session), orderedIdsHint) }
        }
    }

    /** Saves multiple conversations atomically (body before index) and reports exact saved/failed IDs. */
    fun saveConversationsSync(
        sessions: List<LocalSession>,
        orderedIdsHint: List<String>? = null,
    ): BatchSaveResult = runSync {
        saveConversationsLocked(sessions, orderedIdsHint)
    }

    /**
     * Updates ONLY index metadata (title, pinned, archived, workspace, taskMode, updatedAt)
     * without touching `conv-<id>.json`. Essential when a session is still unhydrated!
     */
    fun updateMetadataOnlySync(session: LocalSession, orderedIdsHint: List<String>? = null): Boolean = runSync {
        updateMetadataOnlyLocked(session, orderedIdsHint)
    }

    fun updateMetadataOnlyAsync(session: LocalSession, orderedIdsHint: List<String>? = null) {
        ioExecutor.execute {
            runCatching { updateMetadataOnlyLocked(session, orderedIdsHint) }
        }
    }

    /** Deletes a conversation file and records a deletion tombstone so legacy snapshots never resurrect it. */
    fun deleteConversationSync(id: String): Boolean = runSync {
        deleteConversationLocked(id)
    }

    fun deleteConversationAsync(id: String) {
        ioExecutor.execute {
            runCatching { deleteConversationLocked(id) }
        }
    }

    /**
     * Lossy, idempotent migration from legacy SharedPreferences JSON (`KEY_SESSIONS` / `KEY_MESSAGES`).
     * - Decodes element-by-element so 1 corrupt record never wipes valid sibling records.
     * - Never resurrects IDs recorded in `deletedIds`.
     * - Never downgrades an already-evolved on-disk session (keeps newer `updatedAt` or larger `messages.size`).
     * - Verifies read-back against the chosen version; returns `completed = true` ONLY when every element succeeded.
     */
    fun migrateLegacyIfNeeded(
        legacySessionsJson: String?,
        legacyMessagesJson: String?,
        defaultModel: String,
        defaultWorkspace: String?,
        defaultTaskMode: LocalTaskMode,
    ): LegacyMigrationOutcome = runSync {
        rootDir.mkdirs()
        var index = loadOrRebuildIndexLocked()
        var parseFailures = 0
        val candidates = mutableListOf<LocalSession>()

        if (!legacySessionsJson.isNullOrBlank()) {
            val array = runCatching { json.parseToJsonElement(legacySessionsJson) as? JsonArray }.getOrNull()
            if (array == null) {
                parseFailures++
            } else {
                for (elem in array) {
                    val decoded = runCatching { json.decodeFromJsonElement<LocalSession>(elem) }.getOrNull()
                    if (decoded != null && decoded.id.isNotBlank()) {
                        candidates += decoded
                    } else {
                        parseFailures++
                    }
                }
            }
        } else if (!legacyMessagesJson.isNullOrBlank()) {
            val msgs = runCatching { json.decodeFromString<List<LocalMessage>>(legacyMessagesJson) }.getOrNull()
            if (msgs == null) {
                parseFailures++
            } else if (msgs.isNotEmpty()) {
                candidates += LocalSession(
                    id = "legacy-migrated-session",
                    title = msgs.firstOrNull { it.role == "user" }?.content?.trim()?.take(40).orEmpty().ifBlank { "历史会话" },
                    model = defaultModel,
                    workspace = defaultWorkspace,
                    messages = msgs,
                    taskMode = defaultTaskMode,
                    updatedAt = msgs.lastOrNull()?.timestampMillis ?: System.currentTimeMillis(),
                )
            }
        }

        if (candidates.isEmpty() && parseFailures == 0) {
            return@runSync LegacyMigrationOutcome(completed = true, migratedCount = 0, failedCount = 0)
        }

        var migratedCount = 0
        var writeFailures = 0
        val newEntries = index.entries.toMutableMap()
        val newMigrated = index.migratedLegacyIds.toMutableSet()
        val newOrdered = index.orderedIds.toMutableList()

        for (legacy in candidates) {
            if (legacy.id in index.deletedIds) {
                newMigrated += legacy.id
                continue
            }
            val existingDisk = loadConversationLocked(legacy.id, index)
            val chosen = if (existingDisk != null && isNewerOrRicher(existingDisk, legacy)) {
                existingDisk
            } else {
                legacy
            }

            if (existingDisk != null && chosen === existingDisk) {
                // Already evolved on disk — verify readable and mark migrated
                val verified = loadConversationLocked(chosen.id, index)
                if (verified != null && verified.id == chosen.id && verified.messages.size == chosen.messages.size) {
                    newEntries[chosen.id] = ConversationCatalogEntry.from(verified)
                    if (chosen.id !in newOrdered) newOrdered += chosen.id
                    newMigrated += chosen.id
                    migratedCount++
                } else {
                    writeFailures++
                }
                continue
            }

            val written = writeConversationBodyLocked(chosen)
            if (!written) {
                writeFailures++
                continue
            }
            val verified = readRawConversationFile(chosen.id)
            if (verified != null && verified.id == chosen.id && verified.messages.size == chosen.messages.size) {
                newEntries[chosen.id] = ConversationCatalogEntry.from(chosen)
                if (chosen.id !in newOrdered) newOrdered += chosen.id
                newMigrated += chosen.id
                migratedCount++
            } else {
                writeFailures++
            }
        }

        val filteredOrder = filterExistingIdsLocked(newOrdered, index.deletedIds)
        val updatedIndex = index.copy(
            orderedIds = filteredOrder,
            entries = newEntries.filterKeys { it in filteredOrder },
            migratedLegacyIds = newMigrated,
        )
        val indexOk = writeIndexLocked(updatedIndex)
        if (indexOk) {
            index = updatedIndex
            cachedIndex = updatedIndex
        }

        LegacyMigrationOutcome(
            completed = (parseFailures == 0 && writeFailures == 0 && indexOk),
            migratedCount = migratedCount,
            failedCount = parseFailures + writeFailures + (if (indexOk) 0 else 1),
        )
    }

    /** Waits for all queued background writes to finish (for tests & lifecycle pauses). */
    fun flush() {
        ioExecutor.submit {}.get()
    }

    private fun <T> runSync(block: () -> T): T = ioExecutor.submit(block).get()

    private fun isNewerOrRicher(existing: LocalSession, legacy: LocalSession): Boolean {
        if (existing.updatedAt > legacy.updatedAt) return true
        if (existing.updatedAt == legacy.updatedAt && existing.messages.size >= legacy.messages.size) return true
        return false
    }

    private fun loadPersistedTombstonesLocked(): Set<String> {
        if (!tombstonesFile.isFile) return emptySet()
        return runCatching {
            json.decodeFromString<Set<String>>(tombstonesFile.readText())
        }.getOrDefault(emptySet())
    }

    private fun writePersistedTombstonesLocked(deletedIds: Set<String>) {
        runCatching {
            SafeFileImporter.writeBytesAtomically(
                tombstonesFile,
                json.encodeToString(deletedIds).toByteArray(Charsets.UTF_8),
            )
        }
    }

    private fun loadOrRebuildIndexLocked(): ConversationDiskIndex {
        cachedIndex?.let { return it }
        val persistedTombstones = loadPersistedTombstonesLocked()
        val decoded = if (indexFile.isFile) {
            runCatching { json.decodeFromString<ConversationDiskIndex>(indexFile.readText()) }.getOrNull()
        } else {
            null
        }
        val base = decoded?.copy(deletedIds = decoded.deletedIds + persistedTombstones)
            ?: rebuildIndexFromFilesLocked(deletedIds = persistedTombstones, migratedIds = emptySet())

        // Always recover any orphaned conv-*.json files not listed in orderedIds (and not deleted)
        val orphans = scanOrphanFilesLocked(base.orderedIds.toSet() + base.deletedIds)
        val finalIndex = if (orphans.isNotEmpty() || decoded == null) {
            val mergedEntries = base.entries.toMutableMap()
            val mergedOrder = base.orderedIds.toMutableList()
            for (orphan in orphans) {
                mergedEntries[orphan.id] = ConversationCatalogEntry.from(orphan)
                if (orphan.id !in mergedOrder) mergedOrder += orphan.id
            }
            val cleanedOrder = filterExistingIdsLocked(mergedOrder, base.deletedIds)
            val rebuilt = base.copy(
                schemaVersion = 3,
                orderedIds = cleanedOrder,
                entries = mergedEntries.filterKeys { it in cleanedOrder },
            )
            writeIndexLocked(rebuilt)
            rebuilt
        } else {
            base
        }
        cachedIndex = finalIndex
        return finalIndex
    }

    private fun rebuildIndexFromFilesLocked(
        deletedIds: Set<String>,
        migratedIds: Set<String>,
    ): ConversationDiskIndex {
        val recovered = scanOrphanFilesLocked(deletedIds)
        val sorted = sortSessions(recovered)
        val entries = sorted.associate { it.id to ConversationCatalogEntry.from(it) }
        return ConversationDiskIndex(
            schemaVersion = 3,
            orderedIds = sorted.map { it.id },
            entries = entries,
            migratedLegacyIds = migratedIds,
            deletedIds = deletedIds,
        )
    }

    private fun scanOrphanFilesLocked(skipIds: Set<String>): List<LocalSession> {
        val files = rootDir.listFiles { f ->
            f.isFile && f.name.startsWith("conv-") && f.name.endsWith(".json")
        } ?: return emptyList()
        val found = mutableListOf<LocalSession>()
        for (file in files) {
            val decoded = runCatching { json.decodeFromString<LocalSession>(file.readText()) }.getOrNull() ?: continue
            if (decoded.id.isNotBlank() && decoded.id !in skipIds) {
                found += decoded
            }
        }
        return found.distinctBy { it.id }
    }

    private fun readRawConversationFile(id: String): LocalSession? {
        val file = conversationFile(id)
        if (!file.isFile) return null
        return runCatching { json.decodeFromString<LocalSession>(file.readText()) }.getOrNull()
    }

    private fun loadConversationLocked(id: String, index: ConversationDiskIndex): LocalSession? {
        val body = readRawConversationFile(id) ?: return null
        if (body.id != id) return null
        val catalog = index.entries[id] ?: return body
        return if (catalog.updatedAt >= body.updatedAt) {
            body.copy(
                title = catalog.title,
                model = catalog.model.ifBlank { body.model },
                workspace = catalog.workspace,
                taskMode = catalog.taskMode ?: body.taskMode,
                pinned = catalog.pinned,
                archived = catalog.archived,
                customTitle = catalog.customTitle,
                updatedAt = catalog.updatedAt,
            )
        } else {
            body
        }
    }

    private fun writeConversationBodyLocked(session: LocalSession): Boolean {
        rootDir.mkdirs()
        val target = conversationFile(session.id)
        return runCatching {
            val bytes = json.encodeToString(session).toByteArray(Charsets.UTF_8)
            SafeFileImporter.writeBytesAtomically(target, bytes)
            true
        }.getOrDefault(false)
    }

    private fun saveConversationsLocked(
        sessions: List<LocalSession>,
        orderedIdsHint: List<String>?,
    ): BatchSaveResult {
        rootDir.mkdirs()
        val index = loadOrRebuildIndexLocked()
        val savedIds = linkedSetOf<String>()
        val failedIds = linkedSetOf<String>()
        val nextEntries = index.entries.toMutableMap()
        val nextDeleted = index.deletedIds.toMutableSet()

        for (session in sessions) {
            if (writeConversationBodyLocked(session)) {
                savedIds += session.id
                nextDeleted -= session.id
                nextEntries[session.id] = ConversationCatalogEntry.from(session)
            } else {
                failedIds += session.id
            }
        }

        // Strict body-before-index: only include IDs whose conv-<id>.json actually exists on disk!
        val baseOrder = buildList {
            if (orderedIdsHint != null) addAll(orderedIdsHint)
            addAll(savedIds)
            addAll(index.orderedIds)
        }.distinct()
        val verifiedOrder = filterExistingIdsLocked(baseOrder, nextDeleted)
        val updatedIndex = index.copy(
            schemaVersion = 3,
            orderedIds = verifiedOrder,
            entries = nextEntries.filterKeys { it in verifiedOrder },
            deletedIds = nextDeleted,
        )
        val indexCommitted = writeIndexLocked(updatedIndex)
        if (indexCommitted) cachedIndex = updatedIndex
        return BatchSaveResult(savedIds = savedIds, failedIds = failedIds, indexCommitted = indexCommitted)
    }

    private fun updateMetadataOnlyLocked(session: LocalSession, orderedIdsHint: List<String>?): Boolean {
        rootDir.mkdirs()
        val index = loadOrRebuildIndexLocked()
        if (!conversationFile(session.id).isFile && !index.entries.containsKey(session.id)) {
            return false
        }
        val prevCount = index.entries[session.id]?.messageCount ?: session.messages.size
        val nextEntries = index.entries.toMutableMap()
        nextEntries[session.id] = ConversationCatalogEntry.from(session, preserveMessageCount = prevCount)

        val baseOrder = buildList {
            if (orderedIdsHint != null) addAll(orderedIdsHint)
            addAll(index.orderedIds)
            add(session.id)
        }.distinct()
        val verifiedOrder = filterExistingIdsLocked(baseOrder, index.deletedIds)
        val updated = index.copy(
            schemaVersion = 3,
            orderedIds = verifiedOrder,
            entries = nextEntries.filterKeys { it in verifiedOrder },
        )
        val ok = writeIndexLocked(updated)
        if (ok) cachedIndex = updated
        return ok
    }

    private fun deleteConversationLocked(id: String): Boolean {
        rootDir.mkdirs()
        val index = loadOrRebuildIndexLocked()
        val file = conversationFile(id)
        if (file.exists()) {
            file.delete()
        }
        val nextDeleted = index.deletedIds + id
        writePersistedTombstonesLocked(nextDeleted)
        val updated = index.copy(
            schemaVersion = 3,
            orderedIds = index.orderedIds.filterNot { it == id },
            entries = index.entries - id,
            deletedIds = nextDeleted,
        )
        val ok = writeIndexLocked(updated)
        if (ok) cachedIndex = updated
        return ok
    }

    private fun filterExistingIdsLocked(ids: List<String>, deletedIds: Set<String>): List<String> =
        ids.distinct().filter { id -> id !in deletedIds && conversationFile(id).isFile }

    private fun writeIndexLocked(index: ConversationDiskIndex): Boolean = runCatching {
        val bytes = json.encodeToString(index).toByteArray(Charsets.UTF_8)
        SafeFileImporter.writeBytesAtomically(indexFile, bytes)
        true
    }.getOrDefault(false)

    private fun sortSessions(list: List<LocalSession>): List<LocalSession> =
        list.sortedWith(
            compareByDescending<LocalSession> { it.pinned }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.id },
        )
}
