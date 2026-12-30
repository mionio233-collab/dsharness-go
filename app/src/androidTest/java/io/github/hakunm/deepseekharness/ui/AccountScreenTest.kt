package io.github.hakunm.deepseekharness.ui

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.hakunm.deepseekharness.R
import io.github.hakunm.deepseekharness.data.*
import io.github.hakunm.deepseekharness.ui.theme.DeepSeekHarnessTheme
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class AccountScreenTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private val server = MockWebServer()
    private lateinit var store: AccountStore
    private val user = """{"id":"owned-user","username":"tester","email":"owned@example.com","nickname":"Tester","bio":"","createdAt":1,"updatedAt":1,"emailVerified":true,"hasAvatar":false,"avatarVersion":""}"""
    private val device = """{"id":"phone","kind":"android","name":"Test phone","platform":"android","createdAt":1,"lastSeenAt":1}"""

    @After fun cleanup() {
        if (::store.isInitialized) store.clear()
        server.shutdown()
    }

    private fun setup(): AccountRepository {
        check(context.packageName.endsWith(".workspacetest")) { "Use -PdshWorkspaceTestIsolation=true" }
        store = AccountStore(context)
        store.clear()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val body = when (request.path) {
                    "/api/v1/auth/verification/send" -> """{"challengeId":"owned-challenge","retryAfter":60}"""
                    "/api/v1/auth/verification/verify" -> """{"proof":"owned-proof","expiresIn":240}"""
                    "/api/v1/auth/register", "/api/v1/auth/login" -> """{"user":$user,"device":$device,"accessToken":"owned-access","refreshToken":"owned-refresh"}"""
                    "/api/v1/me" -> """{"user":$user}"""
                    "/api/v1/devices" -> """{"devices":[$device]}"""
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
            }
        }
        server.start()
        return AccountRepository(AccountClient(), store, server.url("/").toString())
    }

    private fun screenshot(name: String) {
        val folder = File(context.getExternalFilesDir(null), "account-ui").apply { mkdirs() }
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun incompleteLoginShowsFieldErrorsWithoutSendingCredentials() {
        val repo = setup()
        compose.setContent { MaterialTheme { AccountScreen(onBack = {}, repositoryOverride = repo) } }
        compose.onNodeWithTag("account-login").performScrollTo().performClick()
        compose.onNodeWithText(context.getString(R.string.auth_account_required)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.auth_password_required)).assertIsDisplayed()
        assertFalse(requests.any { it.path == "/api/v1/auth/login" })
    }

    @Test fun computerQrLoginIsInSignedInDevicesAndBackReturnsToAccountCenter() {
        val repo = setup()
        val account = kotlinx.serialization.json.Json.decodeFromString(AccountUser.serializer(), user)
        store.save(AccountCredential(server.url("/").toString(), "owned-access", "owned-refresh", account.id,
            account.username, "phone", account))
        compose.setContent { DeepSeekHarnessTheme { AccountScreen(onBack = {}, repositoryOverride = repo) } }
        val scan = context.getString(R.string.account_qr_scan)
        val devices = context.getString(R.string.account_login_devices)
        compose.onNodeWithText(scan).assertDoesNotExist()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(devices) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(devices).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText(scan) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(scan).assertIsDisplayed()
        compose.onNodeWithText("Test phone").assertIsDisplayed()
        screenshot("signed-in-devices-with-qr-login")
        compose.onNodeWithContentDescription(context.getString(R.string.back)).performClick()
        compose.onNodeWithText(context.getString(R.string.account_center)).assertIsDisplayed()
        compose.onNodeWithText(scan).assertDoesNotExist()
    }

    @Test fun registrationRequiresEmailAndAccountDetailsBeforeOptionalAvatar() {
        val repo = setup()
        compose.setContent { MaterialTheme { AccountScreen(onBack = {}, repositoryOverride = repo) } }
        compose.onNodeWithText(context.getString(R.string.account_server)).assertDoesNotExist()
        screenshot("login")
        compose.onNodeWithTag("account-open-register").performClick()
        compose.onNodeWithTag("account-field-${R.string.account_password}").assertDoesNotExist()
        compose.onNodeWithTag("account-field-${R.string.account_email}").performTextInput("owned@example.com")
        compose.onNodeWithTag("account-send-code").performClick()
        compose.waitUntil(10_000) { requests.any { it.path == "/api/v1/auth/verification/send" } }
        compose.onNodeWithTag("account-field-${R.string.account_code}").performTextInput("123456")
        compose.onNodeWithTag("account-verify-code").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("account-submit").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("account-field-${R.string.account_username}").performTextInput("tester")
        compose.onNodeWithTag("account-field-${R.string.account_new_password}").performTextInput("password1")
        compose.onNodeWithTag("account-field-${R.string.account_confirm_password}").performTextInput("password1")
        screenshot("verified-registration")
        compose.onNodeWithTag("account-submit").performScrollTo().performClick()
        compose.waitUntil(10_000) { AccountStore.current.value?.user?.emailVerified == true }
        compose.onNodeWithText(context.getString(R.string.auth_avatar_title)).assertIsDisplayed()
        compose.onNodeWithTag("account-avatar-skip").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText(context.getString(R.string.account_center)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Tester").assertIsDisplayed()
        screenshot("account-center")
        compose.onNodeWithText(context.getString(R.string.account_profile)).performClick()
        compose.onNodeWithText(context.getString(R.string.account_id, "owned-user")).assertIsDisplayed()
        screenshot("profile")
        val registration = requests.single { it.path == "/api/v1/auth/register" }.body.readUtf8()
        assertTrue(registration.contains("\"proof\":\"owned-proof\""))
        assertFalse(registration.contains("serverUrl"))
    }
}
