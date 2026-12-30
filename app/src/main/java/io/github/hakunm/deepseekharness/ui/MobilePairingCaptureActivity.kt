package io.github.hakunm.deepseekharness.ui

import android.os.Bundle
import android.app.Activity
import android.content.Intent
import android.view.WindowManager
import com.journeyapps.barcodescanner.CaptureActivity
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/** Pairing QR values are credentials: do not retain their camera image in recents/screenshots. */
class MobilePairingCaptureActivity : CaptureActivity() {
    override fun initializeContent(): DecoratedBarcodeView = super.initializeContent().also { view ->
        view.barcodeView.addStateListener(object : CameraPreview.StateListener {
            override fun previewSized() = Unit
            override fun previewStarted() = Unit
            override fun previewStopped() = Unit
            override fun cameraClosed() = Unit
            override fun cameraError(error: Exception) {
                setResult(Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_CAMERA_ERROR, true))
                finish()
            }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
    }

    companion object {
        const val EXTRA_CAMERA_ERROR = "dsh.mobile.CAMERA_ERROR"
    }
}
