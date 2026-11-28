package ch.wgautoswitch.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import ch.wgautoswitch.android.net.NetworkWatcher
import ch.wgautoswitch.android.store.RulesCodec
import ch.wgautoswitch.android.store.RulesStore
import ch.wgautoswitch.android.store.TunnelStore
import ch.wgautoswitch.android.ui.CurrentNetworkScreen
import ch.wgautoswitch.android.ui.CurrentNetworkState
import ch.wgautoswitch.android.ui.Message
import ch.wgautoswitch.android.ui.NetworkItem
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.classify
import ch.wgautoswitch.decide.suggestTrustRule
import java.io.IOException

/**
 * Entry point. For milestone 2 it shows the "Current network" screen; the Status,
 * Tunnels, Rules and Log tabs follow with the service in milestone 3.
 *
 * Battery: the network watcher only runs between onStart and onStop, i.e. while the
 * screen is visible. Nothing here runs in the background.
 */
class MainActivity : ComponentActivity() {

    private lateinit var rulesStore: RulesStore
    private lateinit var tunnelStore: TunnelStore
    private lateinit var watcher: NetworkWatcher

    private val state = mutableStateOf(CurrentNetworkState())
    private var ifaces: List<Iface> = emptyList()
    private var message: Message? = null

    private val locationRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Re-register so the callback is created again with location info
        watcher.stop()
        watcher.start()
        refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        rulesStore = RulesStore(this)
        tunnelStore = TunnelStore(this)
        watcher = NetworkWatcher(this, Handler(Looper.getMainLooper())) { list ->
            ifaces = list
            refresh()
        }
        setContent {
            WgasTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CurrentNetworkScreen(
                        state = state.value,
                        onSaveTrusted = ::saveTrusted,
                        onGrantLocation = {
                            locationRequest.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                            )
                        },
                        modifier = Modifier.safeDrawingPadding(),
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        watcher.start()
        refresh()
    }

    override fun onStop() {
        watcher.stop()
        message = null
        super.onStop()
    }

    /** Rebuilds the screen state from the latest networks and the stores (small files). */
    private fun refresh() {
        val loaded = rulesStore.load()
        val file = (loaded as? RulesCodec.Result.Ok)?.file ?: RulesCodec.RulesFile()
        val failed = loaded as? RulesCodec.Result.Failed
        val tunnels = tunnelStore.names()
        val settings = file.settings(tunnels, lockdown = false)
        val names = file.rules.map { it.name }

        state.value = CurrentNetworkState(
            networks = ifaces.map { f ->
                NetworkItem(classify(f, file.rules, settings), suggestTrustRule(f, names))
            },
            tunnels = tunnels,
            rulesError = failed?.let { it.code.name to it.path },
            locationGranted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED,
            securityReadable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            message = message,
        )
    }

    /** Appends the rule: existing rules keep their order (first match wins). */
    private fun saveTrusted(rule: Rule) {
        val loaded = rulesStore.load() as? RulesCodec.Result.Ok ?: return   // never overwrite a damaged file
        message = try {
            rulesStore.save(loaded.file.copy(rules = loaded.file.rules + rule))
            Message.Saved(rule.name)
        } catch (_: IOException) {
            Message.SaveFailed
        }
        refresh()
    }
}
