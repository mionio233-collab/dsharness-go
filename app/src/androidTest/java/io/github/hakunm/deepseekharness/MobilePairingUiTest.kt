package io.github.hakunm.deepseekharness

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.client.android.Intents
import com.google.zxing.common.HybridBinarizer
import com.journeyapps.barcodescanner.ScanContract
import io.github.hakunm.deepseekharness.data.SecureConnectionStore
import io.github.hakunm.deepseekharness.ui.ConnectScreen
import io.github.hakunm.deepseekharness.ui.MobilePairingCaptureActivity
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Exercises the real ConnectScreen and ViewModel in the owned test package.
 * Camera results/permission decisions are simulated; physical camera optics are separate evidence.
 */
class MobilePairingUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var viewModel: HarnessViewModel
    private var scans = 0

    @Before fun prepareOwnedApp() {
        val app = compose.activity.application
        check(app.packageName.endsWith(".workspacetest")) { "UI acceptance requires the isolated test package" }
        SecureConnectionStore(app).clear()
        compose.runOnUiThread {
            viewModel = ViewModelProvider(
                compose.activity,
                ViewModelProvider.AndroidViewModelFactory(app),
            )[HarnessViewModel::class.java]
        }
        compose.waitUntil(5_000) { !viewModel.state.value.restoring }
    }

    @After fun cleanOwnedApp() {
        if (::viewModel.isInitialized) compose.runOnUiThread { viewModel.disconnect() }
    }

    private fun render(scanValue: String? = null, permissionGranted: Boolean = true) {
        val registry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?,
            ) {
                Handler(Looper.getMainLooper()).post {
                    when (contract) {
                        is ActivityResultContracts.RequestPermission -> dispatchResult(requestCode, permissionGranted)
                        is ScanContract -> {
                            scans++
                            val intent = contract.createIntent(compose.activity, input as com.journeyapps.barcodescanner.ScanOptions)
                            assertTrue("Scanner must stay inside this app", intent.component?.className == MobilePairingCaptureActivity::class.java.name)
                            assertTrue("Only QR codes should be scanned", intent.getStringExtra(Intents.Scan.FORMATS) == "QR_CODE")
                            dispatchResult(requestCode, if (scanValue == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
                                Intent().apply { if (scanValue != null) putExtra(Intents.Scan.RESULT, scanValue) })
                        }
                        else -> error("Unexpected activity contract in pairing fixture")
                    }
                }
            }
        }
        val owner: ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme {
                    val state by viewModel.state.collectAsState()
                    ConnectScreen(state, viewModel)
                }
            }
        }
    }

    private fun scan() = compose.onNodeWithText(compose.activity.getString(R.string.mobile_scan_pair))
        .performScrollTo().performClick()

    @Test fun invalidQrPreservesTheManualDraftAndDoesNotConnect() {
        render(scanValue = "https://unrelated.example/")
        compose.onNodeWithText(compose.activity.getString(R.string.mobile_pairing_key)).performTextInput("manual draft")
        scan()
        compose.onNodeWithText(compose.activity.getString(R.string.mobile_invalid_qr)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("manual draft").performScrollTo().assertIsDisplayed()
        assertTrue(!viewModel.state.value.connected && !viewModel.state.value.busy)
        assertTrue(scans == 1)
    }

    @Test fun cancelledScanKeepsManualPairingAvailable() {
        render()
        scan()
        compose.waitUntil(5_000) { scans == 1 }
        compose.onNodeWithText(compose.activity.getString(R.string.mobile_scan_pair)).assertIsDisplayed()
        assertTrue(viewModel.state.value.error == null && !viewModel.state.value.connected)
    }

    @Test fun deniedPermissionExplainsManualPairing() {
        // The test package never grants the real camera permission.
        render(permissionGranted = false)
        scan()
        compose.onNodeWithText(compose.activity.getString(R.string.mobile_camera_permission)).assertIsDisplayed()
        assertTrue(scans == 0 && !viewModel.state.value.connected)
    }

    @Test fun manualLinkConnectsThroughTheActualConnectButton() {
        val key = InstrumentationRegistry.getArguments().getString("mobilePairingKey")
        assumeTrue("Owned HTTPS fixture required", !key.isNullOrBlank())
        render()
        compose.onNodeWithText(compose.activity.getString(R.string.mobile_pairing_key)).performTextInput(requireNotNull(key))
        compose.onNodeWithText(compose.activity.getString(R.string.connect)).performScrollTo().performClick()
        compose.waitUntil(45_000) { viewModel.state.value.connected || viewModel.state.value.error != null }
        assertTrue("User Connect button did not establish the native connection", viewModel.state.value.connected)
        assertTrue(viewModel.state.value.healthOk)
        compose.waitUntil(15_000) { viewModel.state.value.eventsConnected }
    }

    @Test fun desktopQrDecodesAndScanResultConnectsWithoutAnExtraTap() {
        val args = InstrumentationRegistry.getArguments()
        val png = args.getString("mobileQrPng")
        assumeTrue("Owned desktop QR fixture required", !png.isNullOrBlank())
        val bytes = Base64.decode(requireNotNull(png), Base64.DEFAULT)
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val decoded = MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))).text
        bitmap.recycle()
        render(scanValue = decoded)
        scan()
        compose.waitUntil(45_000) { viewModel.state.value.connected || viewModel.state.value.error != null }
        assertTrue("Decoded desktop QR did not auto-connect through ConnectScreen", viewModel.state.value.connected)
        assertTrue(scans == 1 && viewModel.state.value.healthOk)
        compose.waitUntil(15_000) { viewModel.state.value.eventsConnected }
    }
}
