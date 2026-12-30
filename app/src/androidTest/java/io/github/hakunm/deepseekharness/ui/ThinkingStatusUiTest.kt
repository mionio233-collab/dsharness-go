package io.github.hakunm.deepseekharness.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.BuildConfig
import io.github.hakunm.deepseekharness.plugins.GoPluginFormat
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

class ThinkingStatusUiTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val thinking by lazy {
        context.assets.open("go-marketplace/go.official.rice.thinking.json").use {
            GoPluginFormat.decode(it.bufferedReader().readText(), BuildConfig.VERSION_CODE).thinking!!
        }
    }
    @Before fun isolate() {
        check(context.packageName.endsWith(".workspacetest"))
        compose.mainClock.autoAdvance = false
    }
    private fun save(name: String, image: ImageBitmap) {
        File(context.getExternalFilesDir(null), "$name.png").outputStream().use {
            image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
    private fun waitForSprite() {
        compose.waitUntil(10_000) {
            compose.mainClock.advanceTimeByFrame()
            val image = compose.onNodeWithTag("thinking-status-sprite").captureToImage()
            image.toPixelMap()[image.width / 2, image.height / 3].blue > 0.3f &&
                image.toPixelMap()[image.width / 2, image.height / 3].red < 0.75f
        }
    }
    @Test fun realAtlasAnimatesAndFitsNarrowLightStatus() {
        compose.setContent { DeepSeekHarnessTheme(darkTheme = false) {
            Surface { Column(Modifier.width(280.dp)) {
                SeekingStatusContent("6 分 13 秒", thinking, Modifier.testTag("rice-status"))
            } }
        } }
        waitForSprite()
        compose.onNodeWithText("蓝色大肥鱼干饭中，用时6 分 13 秒").assertIsDisplayed()
        val before = compose.onNodeWithTag("thinking-status-sprite").captureToImage()
        save("rice-light-start", compose.onNodeWithTag("rice-status").captureToImage())
        compose.mainClock.advanceTimeBy(700)
        val after = compose.onNodeWithTag("thinking-status-sprite").captureToImage()
        val a = before.toPixelMap(); val b = after.toPixelMap()
        var changed = 0
        for (y in 0 until a.height) for (x in 0 until a.width) if (a[x, y] != b[x, y]) changed++
        assertTrue("The sprite must actually change frames", changed > a.width * a.height / 20)
        save("rice-light-bite", compose.onNodeWithTag("rice-status").captureToImage())
        compose.mainClock.advanceTimeBy(700)
        save("rice-light-chew", compose.onNodeWithTag("rice-status").captureToImage())
    }
    @Test fun darkStatusKeepsTheCurrentDurationWhenPluginChanges() {
        val selected = mutableStateOf(thinking)
        val duration = mutableStateOf("6 分 13 秒")
        val enabled = mutableStateOf(true)
        compose.setContent { DeepSeekHarnessTheme(darkTheme = true) {
            Surface { Column(Modifier.width(360.dp)) {
                SeekingStatusContent(duration.value, if (enabled.value) selected.value else null,
                    Modifier.testTag("rice-status"))
            } }
        } }
        waitForSprite()
        compose.runOnIdle { duration.value = "6 分 14 秒" }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("蓝色大肥鱼干饭中，用时6 分 14 秒").assertIsDisplayed()
        save("rice-dark", compose.onNodeWithTag("rice-status").captureToImage())
        compose.runOnIdle { enabled.value = false }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("thinking-status-sprite").assertDoesNotExist()
        compose.onNodeWithText("6 分 14 秒", substring = true).assertIsDisplayed()
        compose.onNodeWithText("蓝色大肥鱼", substring = true).assertDoesNotExist()
    }
}
