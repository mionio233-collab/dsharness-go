package io.github.hakunm.deepseekharness.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.ConnectionMode
import io.github.hakunm.deepseekharness.HarnessState
import io.github.hakunm.deepseekharness.HarnessViewModel
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import io.github.hakunm.deepseekharness.local.*

@RunWith(AndroidJUnit4::class)
class SettingsRedesignTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val models = ViewModelStore()
    private lateinit var store: AccountStore

    @Before fun isolate() {
        check(context.packageName.endsWith(".workspacetest")) { "Use -PdshWorkspaceTestIsolation=true" }
        store = AccountStore(context)
        store.clear()
        MultimodalSettings(context).save(MultimodalConfig())
    }

    @After fun cleanup() {
        models.clear()
        store.clear()
    }

    @Test fun settingsKeepsPhoneAndComputerConfigurationsSeparate() {
        val vm = HarnessViewModel(context.applicationContext as Application)
        models.put("settings", vm)
        compose.setContent {
            MaterialTheme {
                SettingsScreen(HarnessState(restoring = false), vm, onBack = {}, connectionMode = ConnectionMode.OFFLINE)
            }
        }
        compose.onNodeWithText(context.getString(R.string.settings_remote_providers)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.settings_remote_disconnected)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithText(context.getString(R.string.settings_phone_api)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.settings_scope_phone)).assertIsDisplayed()
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithText(context.getString(R.string.mm_section)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-multimodal-page").assertExists()
        compose.onNodeWithText(context.getString(R.string.mm_image)).performClick()
        compose.onNodeWithText(context.getString(R.string.mm_fetch_models)).performScrollTo().assertExists()
    }

    private fun showSettings(state: HarnessState = HarnessState(restoring = false), onAccount: () -> Unit = {}) {
        val vm = HarnessViewModel(context.applicationContext as Application)
        models.put("settings", vm)
        compose.setContent { DeepSeekHarnessTheme {
            CompositionLocalProvider(LocalAccountNavigation provides onAccount) {
                SettingsScreen(state, vm, onBack = {}, connectionMode = ConnectionMode.OFFLINE)
            }
        } }
    }

    private fun back() = compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()

    private fun screenshot(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val directory = File(context.getExternalFilesDir(null), "settings-evidence").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun settingsAccountCardIsLargerAndOpensAccountCenter() {
        val user = AccountUser("account-card-fixture", "tester", "owned@example.com", "测试账号", "", 1, 1)
        store.save(AccountCredential("https://fixture.example", "owned-access", "owned-refresh", user.id, user.username, "phone", user))
        var accountOpened = false
        showSettings(onAccount = { accountOpened = true })
        compose.onNodeWithTag("account-entry").assertIsDisplayed().assertHeightIsAtLeast(96.dp)
        compose.onNodeWithTag("account-entry-avatar", useUnmergedTree = true).assertWidthIsAtLeast(56.dp).assertHeightIsAtLeast(56.dp)
        compose.onNodeWithText("测试账号").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.account_signed_in_as, user.username)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.settings_computers)).assertHasClickAction().assertHeightIsAtLeast(80.dp)
        screenshot("settings-account-larger")
        compose.onNodeWithTag("account-entry").performClick()
        compose.runOnIdle { assertTrue(accountOpened) }
    }

    @Test fun connectionEntriesHaveDistinctContentAndReturnPaths() {
        showSettings()
        compose.onNodeWithText(context.getString(R.string.settings_computers)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-computers-page").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.mobile_pairing_key)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.settings_runtime)).assertDoesNotExist()
        screenshot("computers")
        back()
        compose.onNodeWithText(context.getString(R.string.settings_pairing)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-pairing-page").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.mobile_pairing_key)).assertExists()
        compose.onNodeWithTag("settings-computers-page").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.settings_runtime)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.mobile_remote_hint)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.settings_lan_help)).assertExists()
        screenshot("pairing")
        back()
        compose.onNodeWithText(context.getString(R.string.settings_current_connection)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-connection-page").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.settings_runtime)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.mobile_pairing_key)).assertDoesNotExist()
        screenshot("connection")
        compose.onNodeWithText(context.getString(R.string.settings_computers)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-computers-page").assertIsDisplayed()
        back()
        compose.onNodeWithTag("settings-connection-page").assertExists()
        back()
        compose.onNodeWithTag("settings-page-home").assertExists()
    }

    @Test fun onlineComputerSelectionRequiresSecurityConfirmationAndOfflineIsDisabled() {
        MockWebServer().use { server ->
            server.start()
            val user = AccountUser("directory-fixture", "tester", "owned@example.com", "测试账号", "", 1, 1, emailVerified = true)
            store.save(AccountCredential(server.url("/").toString(), "owned-access", "owned-refresh", user.id, user.username, "phone", user))
            server.enqueue(MockResponse().setBody("""{"devices":[{"id":"online","kind":"pc","name":"测试电脑（在线）","platform":"test","createdAt":1,"lastSeenAt":1,"online":true,"remote":{"origin":"https://fixture.example","instanceId":"abcdefghijklmnop","ca":"owned-ca"}},{"id":"offline","kind":"pc","name":"测试电脑（离线）","platform":"test","createdAt":1,"lastSeenAt":1,"online":false}]}"""))
            var selected: String? = null
            compose.setContent { DeepSeekHarnessTheme {
                SettingsComputersScreen(false, null, onBack = {}, onConnectComputer = { selected = it.id })
            } }
            compose.waitUntil(5000) { compose.onAllNodesWithTag("settings-connect-computer-online").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("settings-connect-computer-offline").assertIsNotEnabled()
            screenshot("computers-online-offline")
            compose.onNodeWithTag("settings-connect-computer-online").performClick()
            assertNull(selected)
            compose.onNodeWithText("abcd-efgh-ijkl-mnop").assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.mobile_security_code_matches)).performClick()
            compose.runOnIdle { assertEquals("online", selected) }
        }
    }

    @Test fun mediaAndModelManagementHaveSeparatePagesAndNestedBack() {
        showSettings()
        compose.onNodeWithText(context.getString(R.string.mm_section)).performScrollTo().performClick()
        for ((resource, page) in listOf(R.string.mm_image to "media_image", R.string.mm_music to "media_music", R.string.mm_video to "media_video")) {
            compose.onNodeWithText(context.getString(resource)).performClick()
            compose.onNodeWithTag("settings-page-$page").assertExists()
            if (page != "media_video") compose.onNodeWithText(context.getString(R.string.mm_video_protocol)).assertDoesNotExist()
            if (page != "media_image") compose.onNodeWithText(context.getString(R.string.mm_image_section_desc)).assertDoesNotExist()
            back()
            compose.onNodeWithTag("settings-multimodal-page").assertExists()
        }
        screenshot("multimodal")
        back()
        compose.onNodeWithText(context.getString(R.string.settings_local_models)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.settings_downloads)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-downloads-page").assertExists()
        back()
        compose.onNodeWithTag("settings-page-local_llm").assertExists()
        compose.onNodeWithText(context.getString(R.string.settings_model_storage)).performScrollTo().performClick()
        compose.onNodeWithTag("settings-model-storage-page").assertExists()
        back()
        compose.onNodeWithTag("settings-page-local_llm").assertExists()
    }

    @Test fun phoneCommandsAreOnlyShownInAdvancedDiagnostics() {
        showSettings()
        compose.onNodeWithText(context.getString(R.string.phone_control_title)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.phone_command_hint)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.settings_advanced_diagnostics)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.phone_command_hint)).assertExists()
        compose.onNodeWithText(context.getString(R.string.settings_hide_diagnostics)).performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.phone_command_hint)).assertDoesNotExist()
    }

    @Test fun cacheCleanupDoesNotDeleteInstalledModelsOrUnknownFiles() = runBlocking {
        val model = LocalModelCatalog.models.first()
        val modelStore = LocalModelStore(context)
        val directory = modelStore.modelsDir.apply { mkdirs() }
        val part = modelStore.partialFile(model.storageFileName)
        val source = File(part.path + ".source")
        val installed = File(directory, "owned-test-installed.gguf")
        val unknown = File(directory, "owned-unknown.part")
        try {
            part.writeBytes(byteArrayOf(1, 2, 3))
            source.writeText("ModelScope")
            installed.writeBytes(byteArrayOf(9))
            unknown.writeBytes(byteArrayOf(8))
            assertEquals(1, ModelDownloader.clearPausedCache(context))
            assertFalse(part.exists())
            assertFalse(source.exists())
            assertTrue(installed.isFile)
            assertTrue(unknown.isFile)
        } finally { listOf(part, source, installed, unknown).forEach { it.delete() } }
    }

    @Test fun confirmedUploadRefreshesVisibleAvatarWithoutAnotherServerRead() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val initial = AccountUser("avatar-fixture", "tester", "owned@example.com", "Tester", "", 1, 1)
            store.save(AccountCredential(server.url("/").toString(), "owned-access", "owned-refresh", initial.id, initial.username, "phone", initial))
            val repo = AccountRepository(AccountClient(), store)
            compose.setContent { MaterialTheme { AccountAvatar(Modifier.size(80.dp).testTag("avatar-refresh")) } }
            compose.waitForIdle()
            val image = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
            val bytes = ByteArrayOutputStream().use { out -> image.compress(Bitmap.CompressFormat.JPEG, 85, out); out.toByteArray() }
            image.recycle()
            val updated = initial.copy(hasAvatar = true, avatarVersion = "confirmed-version")
            server.enqueue(MockResponse().setBody("""{"user":${kotlinx.serialization.json.Json.encodeToString(AccountUser.serializer(), updated)}}"""))
            repo.uploadAvatar(bytes)
            compose.waitUntil(5000) {
                val rendered = compose.onNodeWithTag("avatar-refresh").captureToImage().asAndroidBitmap()
                val pixel = rendered.getPixel(rendered.width / 2, rendered.height / 2)
                Color.red(pixel) > 200 && Color.green(pixel) < 40 && Color.blue(pixel) < 40
            }
            assertEquals("PUT", server.takeRequest().method)
            assertEquals("Avatar display must use the confirmed upload", 1, server.requestCount)
        }
    }
}
