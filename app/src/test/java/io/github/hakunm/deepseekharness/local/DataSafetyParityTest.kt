package io.github.hakunm.deepseekharness.local

import io.github.hakunm.deepseekharness.ui.LocalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataSafetyParityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun safeFileImporterPreservesSelfCopyAndRefusesDirectoryReplacement() {
        val dir = tempFolder.newFolder("ws")
        val existing = File(dir, "demo.txt").apply { writeText("original content") }

        // 1. Self-import must be a safe no-op and never self-truncate/delete
        val same = SafeFileImporter.importFileSync(existing, dir, "demo.txt", SafeFileImportPolicy.ATOMIC_OVERWRITE)
        assertTrue(same.wasSameFile)
        assertEquals("original content", existing.readText())

        // 2. Directory collision must be refused under BOTH policies without touching children
        val subDir = File(dir, "archive").apply { mkdirs() }
        val marker = File(subDir, "keep.txt").apply { writeText("important") }
        val src = tempFolder.newFile("archive").apply { writeText("file payload") }
        for (policy in SafeFileImportPolicy.entries) {
            val ex = runCatching { SafeFileImporter.importFileSync(src, dir, "archive", policy) }.exceptionOrNull()
            assertTrue("Expected SafeFileImportException for $policy", ex is SafeFileImportException)
            assertEquals(SafeFileImportErrorKind.CANNOT_REPLACE_DIRECTORY, (ex as SafeFileImportException).kind)
            assertTrue(subDir.isDirectory)
            assertEquals("important", marker.readText())
        }

        // 3. Unique copy creates sibling without overwriting original
        val second = tempFolder.newFile("demo-new.txt").apply { writeText("new content") }
        val copied = SafeFileImporter.importFileSync(second, dir, "demo.txt", SafeFileImportPolicy.SAVE_AS_UNIQUE_COPY)
        assertFalse(copied.wasSameFile)
        assertEquals("demo (2).txt", copied.destination.name)
        assertEquals("original content", existing.readText())
        assertEquals("new content", copied.destination.readText())

        // 4. Failed validation preserves original file and leaves zero .tmp files
        val badGguf = tempFolder.newFile("bad.gguf").apply { writeText("not a gguf") }
        val targetGguf = File(dir, "model.gguf").apply {
            writeBytes(byteArrayOf(0x47, 0x47, 0x55, 0x46, 0x03, 0x00, 0x00, 0x00))
        }
        val err = runCatching {
            SafeFileImporter.importFileSync(
                source = badGguf,
                destDir = dir,
                preferredFileName = "model.gguf",
                policy = SafeFileImportPolicy.ATOMIC_OVERWRITE,
                validateStaged = { GGUFIntegrityValidator.requireValidGgufFile(it) },
            )
        }.exceptionOrNull()
        assertTrue(err is SafeFileImportException)
        assertTrue(GGUFIntegrityValidator.hasValidGGUFHeader(targetGguf))
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun ggufValidatorChecksMagicAndContentRange() {
        val valid = tempFolder.newFile("good.gguf").apply {
            writeBytes(byteArrayOf(0x47, 0x47, 0x55, 0x46, 0x03, 0x00))
        }
        val invalid = tempFolder.newFile("html.gguf").apply { writeText("<html>404</html>") }
        assertTrue(GGUFIntegrityValidator.hasValidGGUFHeader(valid))
        assertFalse(GGUFIntegrityValidator.hasValidGGUFHeader(invalid))

        assertTrue(GGUFIntegrityValidator.validateContentRange("bytes 100-199/200", 100, 200))
        assertTrue(GGUFIntegrityValidator.validateContentRange("bytes 100-199/*", 100, 200))
        assertFalse(GGUFIntegrityValidator.validateContentRange("bytes 0-199/200", 100, 200))
        assertFalse(GGUFIntegrityValidator.validateContentRange("bytes 100-199/999", 100, 200))
    }

    @Test
    fun conversationDiskStoreProtectsAgainstWriteFailureUnhydratedWipeAndMigrationResurrection() {
        val root = tempFolder.newFolder("convs")
        val store = ConversationDiskStore(root)

        val convA = LocalSession(
            id = "conv-a",
            title = "Alpha",
            model = "deepseek-chat",
            messages = listOf(LocalMessage("user", "hello A")),
            updatedAt = 1000L,
        )
        val convB = LocalSession(
            id = "conv-b",
            title = "Bravo",
            model = "deepseek-chat",
            messages = listOf(LocalMessage("user", "hello B")),
            updatedAt = 2000L,
        )
        val batch = store.saveConversationsSync(listOf(convA, convB))
        assertEquals(setOf("conv-a", "conv-b"), batch.savedIds)
        assertTrue(batch.indexCommitted)

        // Round-3 P0-1: Metadata-only update on unhydrated shell MUST NOT wipe disk messages
        val startup = ConversationDiskStore(root).loadForStartup(preferredActiveId = "conv-a")
        assertTrue("conv-b" in startup.unhydratedIds)
        val shellB = startup.sessions.first { it.id == "conv-b" }
        assertTrue(shellB.messages.isEmpty())
        assertTrue(store.updateMetadataOnlySync(shellB.copy(pinned = true, title = "Pinned B", updatedAt = 3000L)))
        val reloadedB = ConversationDiskStore(root).loadConversation("conv-b")
        assertNotNull(reloadedB)
        assertEquals(1, reloadedB!!.messages.size)
        assertEquals("hello B", reloadedB.messages.single().content)
        assertTrue(reloadedB.pinned)
        assertEquals("Pinned B", reloadedB.title)

        // Round-3 P0-2: Body write failure MUST NOT publish ghost ID into index.json
        val blockedTarget = store.conversationFile("conv-fail")
        blockedTarget.mkdirs() // directory collision prevents body write
        val convFail = LocalSession("conv-fail", "Fail", "m", messages = listOf(LocalMessage("user", "x")), updatedAt = 4000L)
        val failRes = store.saveConversationsSync(listOf(convFail))
        assertTrue("conv-fail" in failRes.failedIds)
        assertFalse("conv-fail" in failRes.savedIds)
        val afterFail = ConversationDiskStore(root).loadForStartup(null)
        assertTrue(afterFail.sessions.none { it.id == "conv-fail" })
        blockedTarget.deleteRecursively()

        // Corrupt index.json auto-rebuilds from conv-*.json without losing valid records
        File(root, "index.json").writeText("{corrupt json")
        val rebuilt = ConversationDiskStore(root).loadForStartup("conv-a")
        assertEquals(setOf("conv-a", "conv-b"), rebuilt.sessions.map { it.id }.toSet())

        // Round-3 P1-1: Deleting a migrated session leaves tombstone so legacy snapshot NEVER resurrects it,
        // and evolved on-disk session with more messages passes read-back verification!
        val evolvedB = reloadedB.copy(
            messages = reloadedB.messages + LocalMessage("assistant", "reply B"),
            updatedAt = 5000L,
        )
        assertTrue(store.saveConversationSync(evolvedB))
        assertTrue(store.deleteConversationSync("conv-a"))

        val legacyJson = """
            [
              {"id":"conv-a","title":"Alpha","model":"m","messages":[{"role":"user","content":"hello A"}],"updatedAt":1000},
              {"id":"conv-b","title":"Bravo","model":"m","messages":[{"role":"user","content":"hello B"}],"updatedAt":2000}
            ]
        """.trimIndent()
        val migration = ConversationDiskStore(root).migrateLegacyIfNeeded(
            legacySessionsJson = legacyJson,
            legacyMessagesJson = null,
            defaultModel = "m",
            defaultWorkspace = null,
            defaultTaskMode = LocalTaskMode.Smart,
        )
        assertTrue("Migration must complete cleanly even when disk has evolved conv-b and deleted conv-a", migration.completed)
        val postMigrate = ConversationDiskStore(root).loadForStartup("conv-b")
        assertTrue("Deleted conv-a must not resurrect", postMigrate.sessions.none { it.id == "conv-a" })
        val postB = ConversationDiskStore(root).loadConversation("conv-b")
        assertEquals(2, postB!!.messages.size)
    }

    @Test
    fun qwen4CrossRepoVisionProjectorPairsStrictlyAndRejectsWrongRevision() {
        val qwen4 = LocalModelCatalog.find("qwen4-35b-a3b-q4_k_m")
        assertNotNull(qwen4)
        val proj = LocalVisionCatalog.forModel(qwen4!!)
        assertNotNull("Qwen4 35B-A3B must pair with its pinned cross-repo vision projector", proj)
        assertEquals("qwen4-35b-a3b-vision", proj!!.id)
        assertNull("Wrong chat model revision must still be rejected", LocalVisionCatalog.forModel(qwen4.copy(revision = "badrev")))
    }
}
