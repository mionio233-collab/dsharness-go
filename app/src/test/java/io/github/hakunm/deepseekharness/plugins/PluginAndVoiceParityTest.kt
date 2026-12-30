package io.github.hakunm.deepseekharness.plugins

import io.github.hakunm.deepseekharness.ui.GoMarketCard
import io.github.hakunm.deepseekharness.ui.mergeMarketCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginAndVoiceParityTest {

    @Test
    fun bundledAuroraV2MatchesCatalogSha256AndHasNoComposerChips() {
        val assetsDir = listOf(
            File("src/main/assets/go-marketplace"),
            File("app/src/main/assets/go-marketplace"),
        ).first { it.isDirectory }

        val catalogRaw = File(assetsDir, "catalog.json").readText(Charsets.UTF_8)
        val catalog = GoPluginFormat.json.decodeFromString<GoCatalog>(catalogRaw)
        val auroraEntry = catalog.plugins.firstOrNull { it.id == "go.official.liquid.aurora" }
            ?: error("go.official.liquid.aurora missing from catalog.json")
        assertEquals(2, auroraEntry.version)
        assertTrue("glass" in auroraEntry.categories)

        val auroraBytes = File(assetsDir, auroraEntry.url).readBytes()
        assertEquals(auroraEntry.sha256.lowercase(), GoPluginFormat.sha256(auroraBytes).lowercase())

        val plugin = GoPluginFormat.decode(auroraBytes.toString(Charsets.UTF_8), 999_999)
        assertEquals(2, plugin.version)
        assertNull("Aurora v2 must not inject composerChips", plugin.composerChips)

        // Verify ALL bundled catalog entries have valid SHA-256 checksums!
        catalog.plugins.forEach { entry ->
            val fileBytes = File(assetsDir, entry.url).readBytes()
            assertEquals(
                "SHA-256 mismatch for ${entry.id}",
                entry.sha256.lowercase(),
                GoPluginFormat.sha256(fileBytes).lowercase(),
            )
        }
    }

    @Test
    fun mergeMarketCardsSortsBundledPetsGlassPetsThinkingDeterministically() {
        val petPackCard = GoMarketCard(
            entry = GoCatalogEntry("p.pack", "Pack Pet", 1, "A", "", "p.json", "a".repeat(64), listOf("pet")),
            source = "",
            preview = GoPlugin(id = "p.pack", name = "Pack Pet", version = 1, author = "A", pet = GoPet(packAsset = "deepy-whale")),
        )
        val glassCard = GoMarketCard(
            entry = GoCatalogEntry("g.aurora", "Aurora", 2, "A", "", "g.json", "b".repeat(64), listOf("glass", "theme")),
            source = "",
            preview = GoPlugin(id = "g.aurora", name = "Aurora", version = 2, author = "A", glassPreset = GoGlassPreset()),
        )
        val thinkingCard = GoMarketCard(
            entry = GoCatalogEntry("t.fish", "Fish", 1, "A", "", "t.json", "c".repeat(64), listOf("thinking")),
            source = "",
            preview = null,
        )
        val bgCard = GoMarketCard(
            entry = GoCatalogEntry("b.bg", "Bg", 1, "A", "", "b.json", "d".repeat(64), listOf("background")),
            source = "",
            preview = null,
        )
        val merged = mergeMarketCards(listOf(bgCard, thinkingCard, glassCard, petPackCard), emptyList(), "")
        assertEquals(listOf("p.pack", "g.aurora", "t.fish", "b.bg"), merged.map { it.entry.id })
    }
}
