package io.github.hakunm.deepseekharness.ui

import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.local.ConversationDiskStore
import io.github.hakunm.deepseekharness.local.ImageSetting
import io.github.hakunm.deepseekharness.local.LocalMessage
import io.github.hakunm.deepseekharness.local.LocalTaskMode
import io.github.hakunm.deepseekharness.local.reasoningEfforts
import io.github.hakunm.deepseekharness.local.withDiscovery
import io.github.hakunm.deepseekharness.markdown.AttachedFormula
import io.github.hakunm.deepseekharness.markdown.MathMarkdownParser
import io.github.hakunm.deepseekharness.plugins.GoMarketplace
import io.github.hakunm.deepseekharness.plugins.GoPluginStore
import io.github.hakunm.deepseekharness.ui.markdown.ComposerFormulaAttachmentChip
import io.github.hakunm.deepseekharness.ui.markdown.ComposerMathPreviewStrip
import io.github.hakunm.deepseekharness.ui.markdown.ComposerMathQuickBar
import io.github.hakunm.deepseekharness.ui.markdown.NativeMathTypesetter
import io.github.hakunm.deepseekharness.ui.markdown.RichMarkdownView
import io.github.hakunm.deepseekharness.ui.markdown.UserMessageFormulaCard
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import java.io.File

/**
 * On-device verification suite for the Dec 29–30 iOS -> Android parity wave on real Android hardware.
 */
@RunWith(AndroidJUnit4::class)
class IosParityDeviceUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun nativeMathTypesetterAndRichMarkdownRenderOnHardwareCanvas() {
        val rendered = NativeMathTypesetter.render(
            latex = """\frac{-b \pm \sqrt{b^2 - 4ac}}{2a} + \sum_{n=1}^{\infty} \begin{pmatrix} a & b \\ c & d \end{pmatrix}""",
            fontSizeSp = 18f,
            isDisplay = true,
            inkColorArgb = AndroidColor.BLACK,
            density = 3f,
        )
        assertTrue("Width should be positive", rendered.widthDp > 40f)
        assertTrue("Height should be positive", rendered.heightDp > 20f)
        val bmp = rendered.imageBitmap.asAndroidBitmap()
        var nonTransparentPixels = 0
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                if ((bmp.getPixel(x, y) ushr 24) > 20) nonTransparentPixels++
            }
        }
        assertTrue("Rendered TeX formula must contain drawn ink pixels", nonTransparentPixels > 100)

        val markdown = """
            ## 二次方程与矩阵

            价格为 $100 到 $200，行内公式 ${'$'}E = mc^2${'$'}。

            $$
            x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}
            $$

            | 表达式 | 含义 |
            | --- | --- |
            | $|x| \le 1$ | 绝对值界 |
            | $\alpha + \beta$ | 希腊字母 |

            ```kotlin
            fun solve(a: Double, b: Double) = -b / (2 * a)
            ```
        """.trimIndent()

        compose.setContent {
            DeepSeekHarnessTheme {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                ) {
                    RichMarkdownView(markdown = markdown, isStreaming = false, streamKey = "device-test-1")
                }
            }
        }

        compose.onNodeWithText("二次方程与矩阵", substring = true).assertIsDisplayed()
        compose.onNodeWithText("表格 · 2 行 × 2 列", substring = true).assertIsDisplayed()
        compose.onNodeWithText("KOTLIN", ignoreCase = true).assertIsDisplayed()
    }

    @Test
    fun composerMathPreviewConfirmChipAndUserFormulaCardFlow() {
        compose.setContent {
            DeepSeekHarnessTheme {
                var text by remember { mutableStateOf("""\frac{x^2 - 1}{x - 1}""") }
                var formulas by remember { mutableStateOf<List<AttachedFormula>>(emptyList()) }
                var collapsed by remember { mutableStateOf(false) }

                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    if (MathMarkdownParser.containsMath(text, allowUnclosedTrailing = true, detectBareLaTeX = true)) {
                        ComposerMathPreviewStrip(
                            text = text,
                            accentColor = Color(0xFF1E6BFF),
                            isDark = false,
                            isCollapsed = collapsed,
                            onToggleCollapsed = { collapsed = !collapsed },
                            onConfirmAsAttachment = {
                                MathMarkdownParser.extractFormulaAttachment(text)?.let { ext ->
                                    formulas = formulas + AttachedFormula(latex = ext.latex)
                                    text = ext.remainingText
                                }
                            },
                        )
                    }
                    formulas.forEach { f ->
                        ComposerFormulaAttachmentChip(
                            formula = f,
                            accentColor = Color(0xFF1E6BFF),
                            isDark = false,
                            onTapInspect = {},
                            onRemove = { formulas = formulas.filterNot { it.id == f.id } },
                        )
                        UserMessageFormulaCard(formula = f, isDark = false)
                    }
                    ComposerMathQuickBar(
                        accentColor = Color(0xFF1E6BFF),
                        isDark = false,
                        onInsert = { text += it },
                    )
                }
            }
        }

        compose.onNodeWithText("公式实时预览").assertIsDisplayed()
        compose.onNodeWithText("确认公式").assertIsDisplayed().performClick()
        compose.onNodeWithText("数学公式").assertIsDisplayed()
        // Quick bar still inserts a new formula template cleanly
        compose.onNodeWithText("a/b").performClick()
        compose.onNodeWithText("公式实时预览").assertIsDisplayed()
    }

    @Test
    fun diskStoreAtomicPersistenceAndAuroraV2BundleWorkOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // 1. Verify bundled Aurora v2 passes full on-device SHA-256 + validator check with no composerChips
        val (auroraEntry, auroraPlugin) = runBlocking {
            val market = GoMarketplace(context)
            val entries = market.catalog("")
            val entry = entries.firstOrNull { it.id == "go.official.liquid.aurora" }
            assertNotNull(entry)
            assertEquals(2, entry!!.version)
            val plugin = market.fetch(entry, "")
            assertEquals(2, plugin.version)
            assertNull(plugin.composerChips)
            entry to plugin
        }

        // 2. Verify ConversationDiskStore atomic fsync + metadata-only update on real Android storage
        val testDir = File(context.cacheDir, "parity-disk-test-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val store = ConversationDiskStore(testDir)
            val s1 = LocalSession(
                id = "dev-s1",
                title = "真机测试会话 1",
                model = "deepseek-chat",
                messages = listOf(LocalMessage("user", "测试公式"), LocalMessage("assistant", "$$\\pi$$")),
                taskMode = LocalTaskMode.Smart,
                updatedAt = 100L,
            )
            val s2 = LocalSession(
                id = "dev-s2",
                title = "真机测试会话 2",
                model = "deepseek-chat",
                messages = listOf(LocalMessage("user", "保留正文")),
                taskMode = LocalTaskMode.Smart,
                updatedAt = 200L,
            )
            val saved = store.saveConversationsSync(listOf(s1, s2))
            assertTrue(saved.indexCommitted)
            assertEquals(setOf("dev-s1", "dev-s2"), saved.savedIds)

            val startup = store.loadForStartup("dev-s2")
            assertTrue("dev-s1" in startup.unhydratedIds)
            assertTrue(store.updateMetadataOnlySync(s1.copy(pinned = true, updatedAt = 300L, messages = emptyList())))
            val hydrated = store.loadConversation("dev-s1")
            assertNotNull(hydrated)
            assertTrue(hydrated!!.pinned)
            assertEquals(2, hydrated.messages.size)
        } finally {
            testDir.deleteRecursively()
        }

        // 3. Render Aurora v2 discovery card via 120Hz DswGlassSurface CARD fast-path + LiquidGlassAmbientBackdrop
        compose.setContent {
            DeepSeekHarnessTheme {
                io.github.neoruaa.glasmio.glass.GlasmioBackdropHost(
                    modifier = Modifier.fillMaxSize(),
                    sampledContent = { _ ->
                        io.github.hakunm.deepseekharness.ui.glass.LiquidGlassAmbientBackdrop(Modifier.fillMaxSize())
                    },
                    overlayContent = { _ ->
                        GoDiscoveryCard(
                            card = GoMarketCard(auroraEntry, "", auroraPlugin),
                            installed = null,
                            enabled = true,
                            onClick = {},
                        )
                    },
                )
            }
        }
        compose.onNodeWithText("极光液态玻璃", substring = true).assertIsDisplayed()
        compose.onNodeWithText("v2").assertIsDisplayed()
    }

    @Test
    fun configureProviderFromInstrumentationArgsIfSupplied() {
        val args = InstrumentationRegistry.getArguments()
        val baseUrl = args.getString("vision_base_url")?.trim().orEmpty()
        val apiKey = args.getString("vision_api_key")?.trim().orEmpty()
        if (baseUrl.isEmpty() || apiKey.isEmpty()) return

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val providerName = args.getString("vision_provider_name")?.trim().orEmpty().ifEmpty { "Vision" }
        val modelsFilePath = args.getString("vision_models_file")?.trim().orEmpty()
        val rawModelsJson = if (modelsFilePath.isNotEmpty() && File(modelsFilePath).isFile) {
            File(modelsFilePath).readText()
        } else {
            ""
        }

        val store = io.github.hakunm.deepseekharness.local.LocalProviderStore(context)
        store.seedIfEmpty()
        var provider = io.github.hakunm.deepseekharness.local.LocalProvider(
            id = "vision-azusan",
            name = providerName,
            protocol = io.github.hakunm.deepseekharness.local.LocalProtocol.OpenAI,
            baseUrl = io.github.hakunm.deepseekharness.local.normalizeBaseUrl(baseUrl),
            apiKey = apiKey,
        )
        if (rawModelsJson.isNotBlank()) {
            val discovery = io.github.hakunm.deepseekharness.local.parseModelDiscovery(rawModelsJson)
            val defaultChat = discovery.ids.firstOrNull { it.equals("deepseek-v4.1-flash-1214", ignoreCase = true) }
                ?: discovery.ids.firstOrNull { it.contains("deepseek-v4.1-flash-1214", ignoreCase = true) }
                ?: discovery.ids.firstOrNull { !io.github.hakunm.deepseekharness.local.MediaModelFilter.image(it) }
                ?: discovery.ids.firstOrNull()
            provider = provider.withDiscovery(discovery).copy(
                models = discovery.ids,
                defaultModel = defaultChat,
            )
            // Also configure Multimodal Image Generation model automatically if an image model was discovered
            val imageModel = discovery.ids.firstOrNull { io.github.hakunm.deepseekharness.local.MediaModelFilter.image(it) }
            if (imageModel != null) {
                val mm = io.github.hakunm.deepseekharness.local.MultimodalSettings(context)
                mm.updateImage(ImageSetting(providerId = provider.id, model = imageModel))
            }
        }
        store.upsert(provider)

        // Select the newly configured provider & default model immediately in LocalModeController
        val controller = LocalModeController.get(context.applicationContext)
        controller.reload()
        val chosenModel = provider.defaultModel
        if (!chosenModel.isNullOrBlank()) {
            controller.select(provider, chosenModel)
        }
        val persisted = store.load().firstOrNull { it.id == provider.id }
        assertNotNull("Configured provider should persist in EncryptedSharedPreferences", persisted)
        assertEquals(io.github.hakunm.deepseekharness.local.normalizeBaseUrl(baseUrl), persisted!!.baseUrl)
        assertTrue("Expected discovered models to be saved", persisted.models.isNotEmpty())
        assertTrue("Expected 5-tier reasoning efforts", "Max" in persisted.reasoningEfforts(chosenModel))
    }
}
