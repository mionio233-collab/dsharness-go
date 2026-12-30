package io.github.hakunm.deepseekharness.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.plugins.GoPluginStore
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.RuleChain
import org.junit.rules.Timeout
import java.io.File

@RunWith(AndroidJUnit4::class)
class GoPluginHubTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(Timeout.seconds(90)).around(compose)

    @Test fun installEnablePauseRollbackAndUninstallWithoutDesktopConnection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".workspacetest")) { "Use -PdshWorkspaceTestIsolation=true; never test against the user's regular app" }
        val store = GoPluginStore.get(context)
        compose.waitUntil(10000) { store.ready.value }
        runBlocking { withContext(Dispatchers.IO) {
            store.uninstall("community.dsh.pet"); store.safeMode(false)
        } }
        compose.setContent { DeepSeekHarnessTheme { GoPluginHubScreen(onBack = {}) } }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("go-plugin-list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("go-plugin-list").performScrollToNode(hasTestTag("go-plugin-install-community.dsh.pet"))
        compose.onNodeWithTag("go-plugin-install-community.dsh.pet").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("确认安装").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(isDialog()).captureToImage().asAndroidBitmap().let { bitmap ->
            File(context.cacheDir, "go-plugin-preview.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        compose.onNodeWithText("确认安装").performClick()
        compose.waitUntil(10000) { store.state.value.installed.any { it.plugin.id == "community.dsh.pet" } }
        assertTrue(store.state.value.active().isEmpty())
        compose.onNodeWithText("立即启用").performClick()
        compose.waitUntil(10000) { store.state.value.active().any { it.id == "community.dsh.pet" } }
        compose.onNodeWithText("返回插件页").performClick()
        compose.onNodeWithTag("go-plugin-list").performScrollToNode(hasTestTag("go-plugin-safe-mode"))
        compose.onNodeWithTag("go-plugin-safe-mode").performClick()
        compose.waitUntil(10000) { store.state.value.safeMode }
        assertTrue(store.state.value.active().isEmpty())
        compose.onNodeWithTag("go-plugin-safe-mode").performClick()
        compose.waitUntil(10000) { !store.state.value.safeMode }
        runBlocking { withContext(Dispatchers.IO) { store.install(store.state.value.installed.first { it.plugin.id == "community.dsh.pet" }.plugin.copy(version = 2)) } }
        compose.onNodeWithTag("go-plugin-list").performScrollToNode(hasText("更多"))
        compose.onNodeWithText("更多").performClick()
        compose.onNodeWithText("回退上一版本").performClick()
        compose.waitUntil(10000) { store.state.value.installed.first { it.plugin.id == "community.dsh.pet" }.plugin.version == 1 }
        assertTrue(store.state.value.active().isEmpty())
        compose.onNodeWithText("更多").performClick()
        compose.onNodeWithText("卸载").performClick()
        compose.onAllNodesWithText("卸载").onLast().performClick()
        compose.waitUntil(10000) { store.state.value.installed.none { it.plugin.id == "community.dsh.pet" } }
    }
}
