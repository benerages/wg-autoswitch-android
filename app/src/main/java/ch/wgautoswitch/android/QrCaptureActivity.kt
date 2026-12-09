package ch.wgautoswitch.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import ch.wgautoswitch.android.store.TransferQr
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.CaptureManager
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

/**
 * Edge-to-edge QR scanner activity replacing zxing-android-embedded's built-in CaptureActivity.
 *
 * The camera preview fills the screen behind transparent system bars on all supported API levels,
 * while the bottom prompt text is padded by system bars and display cutouts so it never collides
 * with the navigation bar or gesture handle on Android 15+.
 *
 * With [EXTRA_TRANSFER] it scans continuously instead: it collects the changing data codes of a
 * phone-to-phone transfer (see [TransferQr]) and returns the reassembled, still encrypted blob
 * in [EXTRA_BLOB].
 */
class QrCaptureActivity : ComponentActivity() {

    private var capture: CaptureManager? = null
    private var assembler: TransferQr.Assembler? = null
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

        if (intent.getBooleanExtra(EXTRA_TRANSFER, false)) {
            startTransferScan()
        } else {
            capture = CaptureManager(this, barcodeView).apply {
                initializeFromIntent(intent, savedInstanceState)
                decode()
            }
        }
    }

    private fun startTransferScan() {
        val collector = TransferQr.Assembler()
        assembler = collector
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        barcodeView.barcodeView.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
        barcodeView.setStatusText(getString(R.string.transfer_scan_prompt))
        // Results arrive on the main thread; the same code is reported again while it is in view
        barcodeView.decodeContinuous { result ->
            when (val r = collector.add(result.text ?: return@decodeContinuous)) {
                TransferQr.Assembler.Result.NotAFrame -> Unit
                is TransferQr.Assembler.Result.Progress ->
                    barcodeView.setStatusText(getString(R.string.transfer_scan_progress, r.received, r.total))
                is TransferQr.Assembler.Result.Complete -> {
                    barcodeView.pause()
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_BLOB, r.blob))
                    finish()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            capture?.onResume() ?: barcodeView.resume()
        } else if (!askedCameraPermission) {
            askedCameraPermission = true
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    override fun onPause() {
        super.onPause()
        capture?.onPause() ?: barcodeView.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        capture?.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_ASKED_CAMERA, askedCameraPermission)
        capture?.onSaveInstanceState(outState)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean =
        barcodeView.onKeyDown(keyCode, event) || super.onKeyDown(keyCode, event)

    companion object {
        /** Boolean: collect the data codes of a phone-to-phone transfer. */
        const val EXTRA_TRANSFER = "ch.wgautoswitch.android.extra.TRANSFER"
        /** ByteArray result: the encrypted transfer blob. */
        const val EXTRA_BLOB = "ch.wgautoswitch.android.extra.BLOB"
        private const val KEY_ASKED_CAMERA = "asked_camera"
    }
}
