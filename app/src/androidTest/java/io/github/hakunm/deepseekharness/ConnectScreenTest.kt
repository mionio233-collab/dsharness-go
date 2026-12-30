package io.github.hakunm.deepseekharness

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.hakunm.deepseekharness.ui.ConnectScreen
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The desktop connection page offers only QR pairing and pairing-key entry. */
@RunWith(AndroidJUnit4::class)
class ConnectScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun showsOnlyQrAndPairingKeyWorkflow() {
        lateinit var viewModel: HarnessViewModel
        compose.runOnUiThread {
            viewModel = ViewModelProvider(compose.activity,
                ViewModelProvider.AndroidViewModelFactory(compose.activity.application))[HarnessViewModel::class.java]
        }
        compose.setContent {
            MaterialTheme {
                val state by viewModel.state.collectAsState()
                ConnectScreen(state, viewModel)
            }
        }
        val activity = compose.activity
        compose.onNodeWithText(activity.getString(R.string.connect_desktop_title)).assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.mobile_scan_pair)).assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.mobile_pairing_key)).assertIsDisplayed()
        compose.onNodeWithText(activity.getString(R.string.connect)).performScrollTo().assertIsDisplayed()
        // Legacy workspace connection and the language toggle are gone from this page.
        compose.onNodeWithText(activity.getString(R.string.server_address)).assertDoesNotExist()
        compose.onNodeWithContentDescription(activity.getString(R.string.language)).assertDoesNotExist()
    }
}
