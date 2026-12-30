package io.github.hakunm.deepseekharness.plugins

import io.github.hakunm.deepseekharness.local.LocalProtocol
import io.github.hakunm.deepseekharness.local.LocalProvider
import org.junit.Assert.*
import org.junit.Test

class GoCommunityPetsTest {
    @Test fun balanceKeysAreOnlySelectedForTheOfficialProviderAndHost() {
        val provider = LocalProvider("deepseek", "DeepSeek", LocalProtocol.OpenAI, "https://api.deepseek.com/v1", "test-key")
        assertTrue(GoWhaleBalance.eligible(provider))
        listOf("http://api.deepseek.com", "https://api.deepseek.com.evil.test/v1", "https://evil.test/v1",
            "https://api.deepseek.com:8443/v1", "https://api.deepseek.com/proxy", "https://user@api.deepseek.com/v1").forEach {
            assertFalse(GoWhaleBalance.eligible(provider.copy(baseUrl = it)))
        }
        assertFalse(GoWhaleBalance.eligible(provider.copy(id = "custom")))
        assertFalse(GoWhaleBalance.eligible(provider.copy(apiKey = "")))
    }
    @Test fun balancePreservesCurrenciesAndDoesNotInventMissingAmounts() {
        assertEquals("CNY 12.3456 · USD 1.00", GoWhaleBalance.parse("""{"balance_infos":[{"currency":"CNY","total_balance":"12.3456"},{"currency":"USD","total_balance":"1.00"}]}"""))
        listOf("{}", """{"balance_infos":[]}""", """{"balance_infos":[{"currency":"CNY","total_balance":"NaN"}]}""").forEach {
            assertTrue(runCatching { GoWhaleBalance.parse(it) }.isFailure)
        }
    }
    @Test fun spriteTracksCannotAddressOutsideTheAtlasOrRunUnbounded() {
        val track = GoSpriteTrack(0, listOf(500, 500))
        val sheet = GoSpriteSheet(8, 9, track, track, track)
        val pet = GoPet(imageBase64 = "placeholder", spriteSheet = sheet)
        val plugin = GoPlugin("test.sprite", "Sprite", author = "Tester", pet = pet)
        assertEquals(sheet, GoPluginFormat.decode(GoPluginFormat.encode(plugin)).pet!!.spriteSheet)
        listOf(sheet.copy(columns = 0), sheet.copy(rows = 17), sheet.copy(idle = track.copy(row = 9)),
            sheet.copy(working = track.copy(durations = emptyList())), sheet.copy(tapped = track.copy(durations = listOf(1)))).forEach {
            assertThrows(IllegalArgumentException::class.java) { GoPluginFormat.decode(GoPluginFormat.encode(plugin.copy(pet = pet.copy(spriteSheet = it)))) }
        }
    }
}
