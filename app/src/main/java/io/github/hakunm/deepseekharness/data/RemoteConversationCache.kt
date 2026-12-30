package io.github.hakunm.deepseekharness.data

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Private, per-computer/device cache. Never shared with phone-local conversations. */
class RemoteConversationCache(directory: File, identity: String) {
    private val folder = File(directory, cacheHash(identity)).apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Small RAM working set. Histories are materialized from disk on demand; keeping every
     * synced conversation alive here exhausted the heap while syncing a large computer
     * account and the app died with OutOfMemoryError.
     */
    private val memory = object : LinkedHashMap<String, CachedConversation>(MEMORY_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedConversation>): Boolean =
            size > MEMORY_ENTRIES
    }

    init {
        discardLegacyLayout()
    }

    @Synchronized fun get(id: String): CachedConversation? = memory[id] ?: runCatching {
        json.decodeFromString(CachedConversation.serializer(), file(id).readText())
    }.getOrNull()?.also { memory[id] = it }

    @Synchronized fun put(id: String, revision: Long, history: ChatHistory) {
        val entry = CachedConversation(revision, history)
        val target = file(id)
        val bytes = json.encodeToString(CachedConversation.serializer(), entry).toByteArray(Charsets.UTF_8)
        io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(target, bytes)
        memory[id] = entry
    }

    @Synchronized fun retain(ids: Set<String>) {
        memory.keys.retainAll(ids)
        val names = ids.map { file(it).name }.toSet()
        folder.listFiles().orEmpty().filter {
            it.isFile && it.name != FORMAT_FILE && it.name !in names
        }.forEach { it.delete() }
    }

    /** Count only histories that will actually be requested, not unchanged cached sessions. */
    fun sessionsNeedingSync(sessions: List<ChatSession>): List<ChatSession> = sessions
        .distinctBy { it.id }
        .filter { session ->
            session.origin != "subagent" && (session.running ||
                get(session.id)?.revision != session.updatedAt)
        }

    @Synchronized fun asset(id: String, reference: String): FileContent? = runCatching {
        val key = cacheHash("$id:${get(id)?.revision}:$reference")
        val dir = File(folder, "media")
        FileContent(File(dir, "$key.bin").readBytes(), "", File(dir, "$key.type").readText())
    }.getOrNull()

    @Synchronized fun putAsset(id: String, reference: String, content: FileContent) {
        val dir = File(folder, "media").apply { mkdirs() }
        val key = cacheHash("$id:${get(id)?.revision}:$reference")
        io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(File(dir, "$key.bin"), content.bytes)
        io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(
            File(dir, "$key.type"),
            content.contentType.orEmpty().toByteArray(Charsets.UTF_8),
        )
    }

    /** Number of entries currently materialized in RAM; used by tests to pin the bound. */
    @Synchronized internal fun memoryEntries(): Int = memory.size

    /**
     * The previous cache format kept every full history in the RAM map above and can contain
     * multi-megabyte entries. Drop it once instead of decoding those files again during the
     * next sync; conversations are re-fetched as bounded previews afterwards.
     */
    private fun discardLegacyLayout() {
        val marker = File(folder, FORMAT_FILE)
        if (marker.isFile) {
            val existingVersion = runCatching { marker.readText().trim() }.getOrNull() ?: return
            if (existingVersion == FORMAT_VERSION) return
        }
        folder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        runCatching {
            io.github.hakunm.deepseekharness.local.SafeFileImporter.writeBytesAtomically(
                marker,
                FORMAT_VERSION.toByteArray(Charsets.UTF_8),
            )
        }
    }

    private fun file(id: String) = File(folder, cacheHash(id) + ".json")

    internal companion object {
        const val FORMAT_FILE = ".cache-format"
        const val FORMAT_VERSION = "2"
        const val MEMORY_ENTRIES = 3
    }
}

@Serializable data class CachedConversation(val revision: Long, val history: ChatHistory)

private fun cacheHash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }

/** Merge a new tail while retaining the already downloaded older pages. */
fun ChatHistory.mergeTail(tail: ChatHistory): ChatHistory = tail.copy(
    events = (events + tail.events).distinctBy { it.event.seq }.sortedBy { it.event.seq },
    hasMore = hasMore && tail.hasMore,
)
