package ch.wgautoswitch.android

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.location.LocationManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import ch.wgautoswitch.android.net.NetworkWatcher
import ch.wgautoswitch.android.service.Command
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.ServiceState
import ch.wgautoswitch.android.service.WgasVpnService
import ch.wgautoswitch.android.store.RulesCodec
import ch.wgautoswitch.android.store.RulesStore
import ch.wgautoswitch.android.store.TunnelImport
import ch.wgautoswitch.android.store.TunnelStore
import ch.wgautoswitch.android.ui.CurrentNetworkScreen
import ch.wgautoswitch.android.ui.CurrentNetworkState
import ch.wgautoswitch.android.ui.LocationHint
import ch.wgautoswitch.android.ui.Message
import ch.wgautoswitch.android.ui.NetworkItem
import ch.wgautoswitch.android.ui.StatusActions
import ch.wgautoswitch.android.ui.TunnelActions
import ch.wgautoswitch.android.ui.logSection
import ch.wgautoswitch.android.ui.statusSection
import ch.wgautoswitch.android.ui.appearanceSection
import ch.wgautoswitch.android.ui.theme.ThemeMode
import ch.wgautoswitch.android.ui.theme.ThemePreference
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.android.ui.tunnelSection
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.classify
import ch.wgautoswitch.decide.suggestTrustRule
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * The single screen for now: status and actions, tunnels, current networks, log.
 * Tabs as in the design follow once the screens grow.
 *
 * Battery: the network watcher and the service listener only run between onStart and
 * onStop, i.e. while the screen is visible.
 */
class MainActivity : ComponentActivity(), StatusActions, TunnelActions {

    private lateinit var rulesStore: RulesStore
    private lateinit var tunnelStore: TunnelStore
    private lateinit var watcher: NetworkWatcher
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val netState = mutableStateOf(CurrentNetworkState())
    private val snapshot = mutableStateOf<Engine.Snapshot?>(null)
    private val defaultTunnel = mutableStateOf<String?>(null)
    private val locationHint = mutableStateOf<LocationHint?>(null)
    private val logEntries = mutableStateOf<List<EventLog.Entry>>(emptyList())

    private var ifaces: List<Iface> = emptyList()
    private var message: Message? = null
    private val serviceListener: (Engine.Snapshot?) -> Unit = { s ->
        snapshot.value = s
        refreshLog()
    }

    private val locationRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        watcher.stop()          // re-register so the callback is created again with location info
        watcher.start()
        refresh()
    }

    /** Android 11+: opens the app's location page, where the user picks "Allow all the time". */
    private val backgroundLocationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refresh()
        WgasVpnService.send(this, Command.Reload)
    }

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) afterVpnConsent()
    }

    private lateinit var themePreference: ThemePreference
    private val themeMode = mutableStateOf(ThemeMode.SYSTEM)

    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        WgasVpnService.send(this, Command.Start)     // works without the permission too, just without a visible notification
    }

    private val openConf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFrom(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        themePreference = ThemePreference(this)
        themeMode.value = themePreference.mode
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        applySystemBars(resolveDark(themeMode.value, systemDark))   // before the first frame
        super.onCreate(savedInstanceState)
        rulesStore = RulesStore(this)
        tunnelStore = TunnelStore(this)
        watcher = NetworkWatcher(this, main) { list ->
            ifaces = list
            refresh()
        }
        setContent {
            val dark = resolveDark(themeMode.value, isSystemInDarkTheme())
            // Status and navigation bar icons follow the app's look, not the phone's:
            // dark icons on the light look, light icons on the dark look.
            DisposableEffect(dark) {
                applySystemBars(dark)
                onDispose { }
            }
            WgasTheme(dark = dark) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val ns = netState.value
                    CurrentNetworkScreen(
                        state = ns,
                        onSaveTrusted = ::saveTrusted,
                        onGrantLocation = {
                            locationRequest.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                            )
                        },
                        modifier = Modifier.safeDrawingPadding(),
                        header = { statusSection(snapshot.value, ns.tunnels.isNotEmpty(), locationHint.value, this@MainActivity) },
                        footer = {
                            tunnelSection(ns.tunnels, defaultTunnel.value, this@MainActivity)
                            appearanceSection(themeMode.value, ::setThemeMode)
                            logSection(logEntries.value)
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        watcher.start()
        ServiceState.observe(serviceListener)
        refresh()
    }

    override fun onStop() {
        watcher.stop()
        ServiceState.remove(serviceListener)
        message = null
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------ location

    override fun fixLocation(hint: LocationHint) {
        when {
            hint == LocationHint.LOCATION_OFF ->
                startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) ->
                // "All the time" can only be asked for once "while in use" is granted
                locationRequest.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            else -> backgroundLocationRequest.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    /**
     * Wi-Fi trust rules only work in the background with location "Allow all the time" and
     * location switched on. Without them the service sees no SSID/BSSID (fail-safe: tunnel on).
     */
    private fun computeLocationHint(rules: List<Rule>): LocationHint? {
        val needed = rules.any { it.kind == Kind.WIFI && it.tunnel == null && (it.ssid != null || it.bssids.isNotEmpty()) }
        if (!needed) return null
        val lm = getSystemService(LocationManager::class.java)
        return when {
            !lm.isLocationEnabled -> LocationHint.LOCATION_OFF
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) || !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ->
                LocationHint.NEED_ALWAYS
            else -> null
        }
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------ appearance

    private fun setThemeMode(mode: ThemeMode) {
        themePreference.mode = mode
        themeMode.value = mode
    }

    private fun resolveDark(mode: ThemeMode, systemDark: Boolean) = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    private fun applySystemBars(dark: Boolean) {
        if (dark) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(DARK_NAV_SCRIM),
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.light(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM),
            )
        }
    }

    // ------------------------------------------------------------ status actions

    override fun start() {
        val consent = VpnService.prepare(this)
        if (consent != null) vpnConsent.launch(consent) else afterVpnConsent()
    }

    private fun afterVpnConsent() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            WgasVpnService.send(this, Command.Start)
        }
    }

    override fun stop() = WgasVpnService.send(this, Command.Stop)
    override fun pause(minutes: Int) = WgasVpnService.send(this, Command.Pause(minutes * 60_000L))
    override fun resume() = WgasVpnService.send(this, Command.Resume)
    override fun manual(on: Boolean) = WgasVpnService.send(this, Command.Manual(on))
    override fun portalLogin() = WgasVpnService.send(this, Command.PortalLogin)

    // ------------------------------------------------------------ tunnel actions

    override fun importFile() = openConf.launch(arrayOf("*/*"))

    override fun importClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        cm.clearPrimaryClip()                         // the private key must not linger in the clipboard
        importText(text, suggested = null)
    }

    private fun importFrom(uri: Uri) {
        io.execute {
            val name = displayName(uri)
            val text = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    val buf = input.readNBytesCompat(TunnelImport.MAX_BYTES + 1)
                    String(buf, Charsets.UTF_8)
                }.orEmpty()
            } catch (_: IOException) {
                ""
            }
            main.post { importText(text, name) }
        }
    }

    private fun importText(text: String, suggested: String?) {
        when (val r = TunnelImport.parse(text)) {
            is TunnelImport.Result.Failed -> show(Message.ImportFailed(r.failure, r.detail))
            is TunnelImport.Result.Ok -> io.execute {
                val existing = tunnelStore.names()
                val name = uniqueTunnelName(suggested?.let { TunnelImport.suggestName(it) } ?: "wg", existing)
                val msg = try {
                    tunnelStore.save(name, r.config)
                    val loaded = rulesStore.load()
                    if (loaded is RulesCodec.Result.Ok && loaded.file.defaultTunnel == null) {
                        rulesStore.save(loaded.file.copy(defaultTunnel = name))   // first tunnel becomes the default
                    }
                    Message.Imported(name, r.warnings)
                } catch (_: IOException) {
                    Message.ImportFailed(TunnelImport.Failure.INVALID_CONFIG, null)
                }
                main.post {
                    WgasVpnService.send(this, Command.Reload)
                    show(msg)
                }
            }
        }
    }

    override fun makeDefault(name: String) {
        val loaded = rulesStore.load() as? RulesCodec.Result.Ok ?: return
        saveRules(loaded.file.copy(defaultTunnel = name))
    }

    override fun delete(name: String) {
        io.execute {
            tunnelStore.delete(name)
            val loaded = rulesStore.load()
            if (loaded is RulesCodec.Result.Ok && loaded.file.defaultTunnel == name) {
                try {
                    rulesStore.save(loaded.file.copy(defaultTunnel = tunnelStore.names().firstOrNull()))
                } catch (_: IOException) {
                }
            }
            main.post {
                WgasVpnService.send(this, Command.Reload)
                show(Message.Deleted(name))
            }
        }
    }

    // ------------------------------------------------------------ rules

    /** Appends the rule: existing rules keep their order (first match wins). */
    private fun saveTrusted(rule: Rule) {
        val loaded = rulesStore.load() as? RulesCodec.Result.Ok ?: return   // never overwrite a damaged file
        if (saveRules(loaded.file.copy(rules = loaded.file.rules + rule))) show(Message.Saved(rule.name))
        else show(Message.SaveFailed)
    }

    private fun saveRules(file: RulesCodec.RulesFile): Boolean = try {
        rulesStore.save(file)
        WgasVpnService.send(this, Command.Reload)
        refresh()
        true
    } catch (_: IOException) {
        false
    }

    // ------------------------------------------------------------ state

    private fun show(m: Message) {
        message = m
        refresh()
    }

    /** Rebuilds the screen state from the latest networks and the stores (small files). */
    private fun refresh() {
        val loaded = rulesStore.load()
        val file = (loaded as? RulesCodec.Result.Ok)?.file ?: RulesCodec.RulesFile()
        val failed = loaded as? RulesCodec.Result.Failed
        val tunnels = tunnelStore.names()
        val settings = file.settings(tunnels, lockdown = false)
        val names = file.rules.map { it.name }

        defaultTunnel.value = file.defaultTunnel
        locationHint.value = computeLocationHint(file.rules)
        netState.value = CurrentNetworkState(
            networks = ifaces.map { f -> NetworkItem(classify(f, file.rules, settings), suggestTrustRule(f, names)) },
            tunnels = tunnels,
            rulesError = failed?.let { it.code.name to it.path },
            locationGranted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED,
            securityReadable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            message = message,
        )
        refreshLog()
    }

    /** The service owns the log while it runs; otherwise read the file (same format). */
    private fun refreshLog() {
        logEntries.value = (ServiceState.log ?: EventLog(File(filesDir, "events.log"))).all()
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun uniqueTunnelName(base: String, existing: Set<String>): String {
        if (base !in existing) return base
        for (i in 2..99) {
            val candidate = base.take(15 - i.toString().length - 1) + "-" + i
            if (candidate !in existing) return candidate
        }
        return base
    }

    private companion object {
        /** Same scrims as androidx' defaults; only visible with 3-button navigation. */
        val LIGHT_NAV_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_NAV_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }

    /** Reads at most [limit] bytes (InputStream.readNBytes(int) is API 33+). */
    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }
}
