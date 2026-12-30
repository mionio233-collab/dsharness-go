package io.github.hakunm.deepseekharness.ui

import io.github.hakunm.deepseekharness.plugins.*
import org.junit.Assert.*
import org.junit.Test

class GoMarketPresentationTest {
    private val entry = GoCatalogEntry("test.pet", "Whale", 1, "Author", url = "pet.json", sha256 = "a".repeat(64))
    private val builtin = GoMarketCard(entry, "", GoPlugin(entry.id, entry.name, author = entry.author, pet = GoPet()))
    @Test fun duplicateRemoteKeepsOfflinePackageButNewVersionNeverUsesOldPreview() {
        assertEquals(listOf(builtin), mergeMarketCards(listOf(builtin), listOf(entry), "https://example.com/catalog"))
        val updated = mergeMarketCards(listOf(builtin), listOf(entry.copy(version = 2)), "https://example.com/catalog").single()
        assertEquals(2, updated.entry.version)
        assertNull(updated.preview)
        assertTrue(updated.source.isNotBlank())
    }
    @Test fun retiredExamplesStayHiddenEvenWhenAnOldRemoteCatalogStillListsThem() {
        val oldMist = GoCatalogEntry("go.sample.mist", "Mist", 1, "Example", url = "mist.json", sha256 = "b".repeat(64))
        val oldForest = oldMist.copy(id = "go.sample.forest", name = "Forest", url = "forest.json")
        assertTrue(mergeMarketCards(emptyList(), listOf(oldMist, oldForest), "https://example.com/catalog.json").isEmpty())
    }
    @Test fun filtersActualCapabilitiesAndSearchesAuthorIgnoringCase() {
        assertTrue(builtin.matches("author", "宠物"))
        assertFalse(builtin.matches("author", "背景"))
        val unknown = GoMarketCard(entry, "remote")
        assertFalse(unknown.matches("", "宠物"))
        assertTrue(unknown.matches("", "全部"))
        assertTrue(GoMarketCard(entry.copy(categories = listOf("pet")), "remote").matches("whale", "宠物"))
    }
}
