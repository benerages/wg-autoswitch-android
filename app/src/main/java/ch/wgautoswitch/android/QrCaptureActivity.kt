package ch.wgautoswitch.android

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.journeyapps.barcodescanner.CaptureManager
import com.journeyapps.barcodescanner.DecoratedBarcodeView

/**
 * Edge-to-edge QR scanner activity replacing zxing-android-embedded's built-in CaptureActivity.
 *
 * The camera preview fills the screen behind transparent system bars on all supported API levels,
 * while the bottom prompt text is padded by system bars and display cutouts so it never collides
 * with the navigation bar or gesture handle on Android 15+.
 */
class QrCaptureActivity : ComponentActivity() {

    private lateinit var capture: CaptureManager
    private lateinit var barcodeView: DecoratedBarcodeView
    private var askedCameraPermission = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        askedCameraPermission = savedInstanceState?.getBoolean(KEY_ASKED_CAMERA, false) ?: false

        barcodeView = DecoratedBarcodeView(this)
        barcodeView.statusView?.let { status ->
            val padLeft = status.paddingLeft
            val padTop = status.paddingTop
            val padRight = status.paddingRight
            val padBottom = status.paddingBottom
            val extraBottom = (16 * resources.displayMetrics.density).toInt()
            ViewCompat.setOnApplyWindowInsetsListener(barcodeView) { _, windowInsets ->
                val bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
                status.setPadding(
                    padLeft + bars.left,
                    padTop,
                    padRight + bars.right,
                    padBottom + bars.bottom + extraBottom,
                )
                windowInsets
            }
        }
        setContentView(barcodeView)

        capture = CaptureManager(this, barcodeView)
        capture.initializeFromIntent(intent, savedInstanceState)
        capture.decode()
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            capture.onResume()
        } else if (!askedCameraPermission) {
            askedCameraPermission = true
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        capture.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        capture.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ASKED_CAMERA, askedCameraPermission)
        capture.onSaveInstanceState(outState)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        barcodeView.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)

    private companion object {
        const val KEY_ASKED_CAMERA = "asked_camera"
    }
}
