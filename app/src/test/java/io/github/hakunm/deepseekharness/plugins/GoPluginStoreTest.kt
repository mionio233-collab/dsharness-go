package io.github.hakunm.deepseekharness.plugins

import android.content.ContextWrapper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GoPluginStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val context get() = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getFilesDir(): File = temporary.root
    }
    private fun open(): GoPluginStore = GoPluginStore(context).also { store -> runBlocking { withTimeout(5000) { store.ready.first { it } } } }
    private val cat = GoPlugin("test.cat", "Cat", author = "Tester", pet = GoPet())
    @Test fun retiredBuiltinCatIsRemovedButLocalCatsSurviveMigration() {
        val old = cat.copy(id = "go.sample.cat")
        val store = open()
        store.install(old, "builtin"); store.setEnabled(old.id, true)
        assertTrue(open().state.value.installed.isEmpty())
        assertTrue(open().state.value.installed.isEmpty())
        val custom = open(); custom.install(old, "local"); custom.setEnabled(old.id, true)
        assertEquals(listOf(old), open().state.value.active())
    }
    @Test fun retiredBuiltinExampleThemesAreRemovedButSameIdLocalThemeSurvives() {
        val mist = GoPlugin("go.sample.mist", "Mist", author = "Example", background = GoBackground())
        val forest = mist.copy(id = "go.sample.forest", background = null, theme = GoTheme("#187454", "#7CDBB4"))
        val store = open(); store.install(mist, "builtin"); store.install(forest, "builtin")
        assertTrue(open().state.value.installed.isEmpty())
        val local = open(); local.install(forest, "local")
        assertEquals(listOf(forest), open().state.value.installed.map { it.plugin })
    }
    @Test fun installIsInactiveAndSurvivesRecreation() {
        val store = open(); store.install(cat, "https://example.com/catalog.json")
        assertTrue(store.state.value.active().isEmpty())
        store.setEnabled(cat.id, true)
        assertEquals(listOf(cat), open().state.value.active())
    }
    @Test fun newCapabilitiesNeverAutoEnableAndRollbackRestoresProvenance() {
        val store = open(); store.install(cat, "https://example.com/catalog.json"); store.setEnabled(cat.id, true)
        store.install(cat.copy(version = 2, instructions = "New skill"), "local")
        assertTrue(store.state.value.active().isEmpty())
        store.rollback(cat.id)
        val restored = open().state.value.installed.single()
        assertEquals(cat, restored.plugin)
        assertEquals("https://example.com/catalog.json", restored.source)
        assertFalse(restored.enabled)
    }
    @Test fun conflictingPetStopsButBackgroundStaysActive() {
        val store = open()
        val background = cat.copy(id = "test.bg", pet = null, background = GoBackground())
        val other = cat.copy(id = "test.other")
        listOf(cat, background, other).forEach { store.install(it) }
        store.setEnabled(cat.id, true); store.setEnabled(background.id, true); store.setEnabled(other.id, true)
        assertEquals(setOf(background.id, other.id), store.state.value.active().map { it.id }.toSet())
    }
    @Test fun safeModeSuppressesSkillsAndVisualsWithoutLosingSelection() {
        val store = open(); store.install(cat.copy(instructions = "User skill")); store.setEnabled(cat.id, true)
        assertTrue(store.instructions().contains("User skill"))
        store.safeMode(true)
        assertEquals("", store.instructions()); assertTrue(open().state.value.active().isEmpty())
        store.safeMode(false); assertEquals(1, store.state.value.active().size)
    }
    @Test fun uninstallRemovesActiveAndRollbackData() {
        val store = open(); store.install(cat); store.install(cat.copy(version = 2)); store.setEnabled(cat.id, true)
        store.uninstall(cat.id)
        assertTrue(open().state.value.installed.isEmpty())
    }
    @Test fun invalidUpdateCannotDestroyWorkingVersion() {
        val store = open(); store.install(cat); store.setEnabled(cat.id, true)
        assertThrows(IllegalArgumentException::class.java) { store.install(cat.copy(pet = GoPet(sizeDp = 999))) }
        assertEquals(listOf(cat), open().state.value.active())
    }
    @Test fun corruptDiskFailsClosedAndDoesNotOverwriteEvidence() {
        val file = File(temporary.root, "go-plugins/state.json").apply { parentFile!!.mkdirs(); writeText("broken") }
        val store = open()
        assertNotNull(store.loadError.value); assertTrue(store.state.value.active().isEmpty())
        assertThrows(IllegalStateException::class.java) { store.install(cat) }
        assertEquals("broken", file.readText())
    }
}
