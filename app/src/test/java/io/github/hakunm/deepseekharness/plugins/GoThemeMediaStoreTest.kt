package io.github.hakunm.deepseekharness.plugins

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoThemeMediaStoreTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun webWallpaperEntriesCannotEscapeTheirFolder() {
        val root = temp.newFolder("theme")
        GoThemeMediaStore.safe(root, "assets/background.webp")
        listOf("../secret", "assets/../../secret", "/absolute", "C:/secret", "assets\\secret").forEach { path ->
            assertThrows(IllegalArgumentException::class.java) { GoThemeMediaStore.safe(root, path) }
        }
    }
}
