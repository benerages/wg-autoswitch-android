package ch.wgautoswitch.android

import android.Manifest
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.location.LocationManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.core.net.toUri
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import ch.wgautoswitch.android.net.NetworkWatcher
import ch.wgautoswitch.android.net.TlsProber
import ch.wgautoswitch.android.net.WifiScanner
import ch.wgautoswitch.android.service.ApLearner
import ch.wgautoswitch.android.service.Command
import ch.wgautoswitch.android.service.Engine
import ch.wgautoswitch.android.service.EventLog
import ch.wgautoswitch.android.service.ServiceState
import ch.wgautoswitch.android.service.TunnelStall
import ch.wgautoswitch.android.service.TunnelStats
import ch.wgautoswitch.android.service.WgasVpnService
import ch.wgautoswitch.android.store.BackupCodec
import ch.wgautoswitch.android.store.BackupCrypto
import ch.wgautoswitch.android.store.RulesCodec
import ch.wgautoswitch.android.store.TransferCrypto
import ch.wgautoswitch.android.store.TransferQr
import ch.wgautoswitch.android.store.RulesStore
import ch.wgautoswitch.android.store.TunnelImport
import ch.wgautoswitch.android.store.TunnelStore
import ch.wgautoswitch.android.ui.ApPickerState
import ch.wgautoswitch.android.ui.BackupDialog
import ch.wgautoswitch.android.ui.BackupFailure
import ch.wgautoswitch.android.ui.BatteryMode
import ch.wgautoswitch.android.ui.CurrentNetworkState
import ch.wgautoswitch.android.ui.EditorState
import ch.wgautoswitch.android.ui.HintPreference
import ch.wgautoswitch.android.ui.KeepaliveImportState
import ch.wgautoswitch.android.ui.LocationHint
import ch.wgautoswitch.android.ui.LocationRequest
import ch.wgautoswitch.android.ui.MainActions
import ch.wgautoswitch.android.ui.MainScreen
import ch.wgautoswitch.android.ui.Message
import ch.wgautoswitch.android.ui.NetworkItem
import ch.wgautoswitch.android.ui.RuleEditorState
import ch.wgautoswitch.android.ui.RuleForm
import ch.wgautoswitch.android.ui.Tab
import ch.wgautoswitch.android.ui.TlsProbeError
import ch.wgautoswitch.android.ui.UiState
import ch.wgautoswitch.android.ui.theme.ThemeMode
import ch.wgautoswitch.android.ui.theme.ThemePreference
import ch.wgautoswitch.android.ui.theme.WgasTheme
import ch.wgautoswitch.decide.ConfigError
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.MAX_RULES
import ch.wgautoswitch.decide.MAX_TUNNELS
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Settings as DecideSettings
import ch.wgautoswitch.decide.TlsPin
import ch.wgautoswitch.decide.classify
import ch.wgautoswitch.decide.groupMatchingAps
import ch.wgautoswitch.decide.isValidTunnelName
import ch.wgautoswitch.decide.mergeBssids
import ch.wgautoswitch.decide.suggestForNetwork
import ch.wgautoswitch.decide.validate
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import java.io.IOException
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * The single activity: tabs Status · Tunnels · Rules · Log, plus the tunnel editor.
 *
 * Battery: the network watcher, the service listener and the statistics only run between
 * onStart and onStop, i.e. while the app is visible. Nothing here runs in the background.
 */
class MainActivity : ComponentActivity(), MainActions {

    private lateinit var rulesStore: RulesStore
    private lateinit var tunnelStore: TunnelStore
    private lateinit var watcher: NetworkWatcher
    private lateinit var themePreference: ThemePreference
    private lateinit var hintPreference: HintPreference
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val ui = mutableStateOf(UiState())
    private val statsState = mutableStateOf<TunnelStats?>(null)
    private var ifaces: List<Iface> = emptyList()

    /** Lifecycle-scoped in-memory holder for secrets so private keys never touch Binder IPC. */
    private val retained: MainRetainedState by lazy {
        ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    @Suppress("UNCHECKED_CAST")
                    return MainRetainedState() as T
                }
            },
        )[MainRetainedState::class.java]
    }

    private val serviceListener: (Engine.Snapshot?) -> Unit = { s ->
        if (s == null) statsState.value = null
        val presenceChanged = (s == null) != (ui.value.snapshot == null)
        // Lockdown may only become known while running (Android starts the service again when
        // the Always-on setting changes); it switches strict mode, so read the values again
        val strictChanged = s?.strict != ui.value.snapshot?.strict
        update { it.copy(snapshot = s) }
        refresh()
        if (presenceChanged || strictChanged) refreshPowerState()
    }

    private val learningListener: (ApLearner.Session?) -> Unit = { session ->
        update { it.copy(learning = session) }
    }

    private val stallListener: (TunnelStall?) -> Unit = { stall ->
        update { it.copy(tunnelStall = stall) }
    }

    private val locationRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        watcher.stop()          // re-register so the callback is created again with location info
        watcher.start()
        refresh()
        WgasVpnService.send(this, Command.RefreshNetworks)
    }

    /** Android 11+: opens the app's location page, where the user picks "Allow all the time". */
    private val backgroundLocationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refresh()
        WgasVpnService.send(this, Command.RefreshNetworks)
    }

    private val vpnConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) afterVpnConsent()
    }

    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        WgasVpnService.send(this, Command.Start)     // works without the permission too, just without a visible notification
    }

    /** QR import (zxing, no Google services); the scanner asks for the camera itself, only now. */
    private val qrScan = registerForActivityResult(ScanContract()) { r ->
        r.contents?.let { importText(it, null) }
    }

    private val openConf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFrom(uri)
    }

    private val createRulesBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) exportRulesTo(uri)
    }

    private val openRulesBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importRulesFrom(uri)
    }

    private val createFullBackup = registerForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        if (uri != null) exportBackupTo(uri) else retained.exportPassword = null
    }

    private val openFullBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importBackupFrom(uri)
    }

    /** QR transfer, old phone: scans the new phone's receive code. */
    private val keyScan = registerForActivityResult(ScanContract()) { r ->
        r.contents?.let(::sendTo)
    }

    /** QR transfer, new phone: the reassembled, still encrypted data codes. */
    private val transferScan = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val blob = r.data?.getByteArrayExtra(QrCaptureActivity.EXTRA_BLOB)
        if (r.resultCode == RESULT_OK && blob != null) openTransfer(blob)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        themePreference = ThemePreference(this)
        hintPreference = HintPreference(this)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        applySystemBars(resolveDark(themePreference.mode, systemDark))   // before the first frame
        super.onCreate(savedInstanceState)
        rulesStore = RulesStore(this)
        tunnelStore = TunnelStore(this)
        val restored = savedInstanceState?.let(::restoreUiState)
        if (savedInstanceState == null) {
            retained.editor = null
            retained.pendingImport = null
            retained.pendingRulesImport = null
            retained.clearBackup()
        }
        update { (restored ?: it).copy(themeMode = themePreference.mode, appVersion = appVersion()) }
        watcher = NetworkWatcher(this, main) { list ->
            ifaces = list
            ServiceState.feedLearningIfaces(list)
            if (ServiceState.learningSnapshot()?.expired == false) {
                runIo {
                    val scanned = WifiScanner.read(this)
                    postMain { ServiceState.feedLearningScan(scanned) }
                }
            }
            refresh()
        }
        setContent {
            val state = ui.value
            val dark = resolveDark(state.themeMode, isSystemInDarkTheme())
            // Status and navigation bar icons follow the app's look, not the phone's
            DisposableEffect(dark) {
                applySystemBars(dark)
                onDispose { }
            }
            // The editor shows the private key, the backup dialogs its password:
            // no screenshots, no recent-apps preview
            val secure = state.editor != null || state.backup != null
            DisposableEffect(secure) {
                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose { }
            }
            WgasTheme(dark = dark) {
                MainScreen(state, { statsState.value }, this@MainActivity)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        watcher.start()
        ServiceState.observe(serviceListener)
        ServiceState.observeLearning(learningListener)
        ServiceState.observeStall(stallListener)
        update { it.copy(visible = true) }
        refresh()
        refreshPowerState()
    }

    /**
     * Always-on VPN and the app's battery setting. Both change only in Android's settings,
     * so reading them when the app comes to the front (and when the service starts or stops)
     * is enough: no listener, no polling.
     */
    private fun refreshPowerState() {
        val battery = when {
            getSystemService(ActivityManager::class.java).isBackgroundRestricted -> BatteryMode.RESTRICTED
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) -> BatteryMode.UNRESTRICTED
            else -> BatteryMode.OPTIMIZED
        }
        // Only while protection runs: a stopping service still exists for a moment and would
        // report "off" for both, which is not known – it is simply not running
        val service = WgasVpnService.instance?.takeIf { ui.value.snapshot != null }
        val alwaysOn = service?.alwaysOnEnabled()
        val lockdown = service?.lockdownEnabled()
        // Switched on since the hint was closed: should it go off again, say so again
        if (alwaysOn == true) hintPreference.alwaysOnDismissed = false
        val dismissed = hintPreference.alwaysOnDismissed
        update { it.copy(battery = battery, alwaysOn = alwaysOn, lockdown = lockdown, alwaysOnHintDismissed = dismissed) }
    }

    override fun dismissAlwaysOnHint() {
        hintPreference.alwaysOnDismissed = true
        update { it.copy(alwaysOnHintDismissed = true) }
    }

    override fun onStop() {
        watcher.stop()
        ServiceState.remove(serviceListener)
        ServiceState.removeLearning(learningListener)
        ServiceState.removeStall(stallListener)
        statsState.value = null
        update { it.copy(visible = false, message = null) }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val s = ui.value
        outState.putString(KEY_TAB, s.tab.name)
        outState.putBoolean(KEY_SETTINGS, s.settings)
        s.locationDisclosure?.let { outState.putString(KEY_DISCLOSURE, it.name) }
        s.ruleEditor?.let { re ->
            outState.putBoolean(KEY_RULE_EDITOR, true)
            outState.putString(KEY_RULE_ORIGINAL_NAME, re.originalName)
            outState.putStringArrayList(KEY_RULE_TUNNELS, ArrayList(re.tunnels))
            outState.putStringArrayList(KEY_RULE_ERRORS, ArrayList(re.errors.map { it.name }))
            val f = re.form
            outState.putString(KEY_RULE_NAME, f.name)
            outState.putString(KEY_RULE_KIND, f.kind.name)
            outState.putString(KEY_RULE_TUNNEL, f.tunnel)
            outState.putString(KEY_RULE_SSID, f.ssid)
            outState.putString(KEY_RULE_BSSIDS, f.bssids)
            outState.putString(KEY_RULE_SECURITY, f.security?.name)
            outState.putString(KEY_RULE_DNS, f.dnsSuffix)
            outState.putString(KEY_RULE_GATEWAY, f.gatewayIp)
            outState.putString(KEY_RULE_DHCP, f.dhcpServer)
            outState.putString(KEY_RULE_TLS_PIN, f.tlsPin)
            outState.putString(KEY_RULE_TLS_HOST, re.tlsHost)
        }
        // Keep the tunnel editor draft in-process only (never write private keys into Binder IPC)
        retained.editor = s.editor
        retained.backupDialog = s.backup
    }

    private fun restoreUiState(b: Bundle): UiState {
        val tab = Tab.entries.firstOrNull { it.name == b.getString(KEY_TAB) } ?: Tab.STATUS
        val disclosure = LocationRequest.entries.firstOrNull { it.name == b.getString(KEY_DISCLOSURE) }
        val ruleEditor = if (b.getBoolean(KEY_RULE_EDITOR, false)) {
            val originalName = b.getString(KEY_RULE_ORIGINAL_NAME)
            val kind = Kind.entries.firstOrNull { it.name == b.getString(KEY_RULE_KIND) } ?: Kind.WIFI
            val security = Security.entries.firstOrNull { it.name == b.getString(KEY_RULE_SECURITY) }
            val errors = b.getStringArrayList(KEY_RULE_ERRORS)
                ?.mapNotNull { n -> RuleForm.Error.entries.firstOrNull { it.name == n } }
                ?.toSet()
                .orEmpty()
            RuleEditorState(
                originalName = originalName,
                form = RuleForm(
                    name = b.getString(KEY_RULE_NAME).orEmpty(),
                    kind = kind,
                    tunnel = b.getString(KEY_RULE_TUNNEL),
                    ssid = b.getString(KEY_RULE_SSID).orEmpty(),
                    bssids = b.getString(KEY_RULE_BSSIDS).orEmpty(),
                    security = security,
                    dnsSuffix = b.getString(KEY_RULE_DNS).orEmpty(),
                    gatewayIp = b.getString(KEY_RULE_GATEWAY).orEmpty(),
                    dhcpServer = b.getString(KEY_RULE_DHCP).orEmpty(),
                    tlsPin = b.getString(KEY_RULE_TLS_PIN),
                ),
                tunnels = b.getStringArrayList(KEY_RULE_TUNNELS).orEmpty(),
                errors = errors,
                tlsHost = b.getString(KEY_RULE_TLS_HOST).orEmpty(),
            )
        } else {
            null
        }
        val pendingKeepalive = retained.pendingImport?.result?.warnings
            ?.filterIsInstance<TunnelImport.Warning.KeepaliveSet>()
            ?.firstOrNull()
            ?.let { KeepaliveImportState(it.seconds) }
        return UiState(
            tab = tab,
            settings = b.getBoolean(KEY_SETTINGS, false),
            locationDisclosure = disclosure,
            editor = retained.editor,
            ruleEditor = ruleEditor,
            keepaliveImport = pendingKeepalive,
            confirmRulesImport = retained.pendingRulesImport != null,
            backup = restoreBackupDialog(),
        )
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun runIo(block: () -> Unit) {
        if (io.isShutdown) return
        try {
            io.execute(block)
        } catch (_: RejectedExecutionException) {
            // Activity is shutting down
        }
    }

    private fun postMain(block: () -> Unit) {
        main.post {
            if (!isDestroyed) block()
        }
    }

    private inline fun update(f: (UiState) -> UiState) {
        ui.value = f(ui.value)
    }

    private fun show(m: Message?) = update { it.copy(message = m) }

    // ------------------------------------------------------------ navigation

    override fun selectTab(tab: Tab) = update { it.copy(tab = tab, message = null) }

    // ------------------------------------------------------------ status actions

    override fun start() {
        val consent = VpnService.prepare(this)
        if (consent != null) vpnConsent.launch(consent) else afterVpnConsent()
    }

    private fun afterVpnConsent() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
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

    override fun openInternetPanel() {
        try {
            startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                // no settings activity on this device
            }
        }
    }

    override fun tryOtherTunnel(tunnel: String?) {
        if (tunnel != null) {
            switchTunnel(tunnel, on = true)
        } else {
            selectTab(Tab.TUNNELS)
        }
    }

    override fun reconnect() = WgasVpnService.send(this, Command.Reconnect)

    override fun auto() = WgasVpnService.send(this, Command.Auto)

    override fun switchTunnel(name: String, on: Boolean) =
        WgasVpnService.send(this, if (on) Command.Manual(on = true, tunnel = name) else Command.Manual(on = false))

    override fun requestStats() {
        WgasVpnService.instance?.statistics { s ->
            if (!isDestroyed) statsState.value = s
        }
    }

    // ------------------------------------------------------------ location

    // Every location prompt is preceded by the prominent disclosure (Google Play policy)
    override fun grantLocation() = update { it.copy(locationDisclosure = LocationRequest.WHILE_IN_USE) }

    override fun fixLocation(hint: LocationHint) {
        when {
            hint == LocationHint.LOCATION_OFF -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            // "All the time" can only be asked for once "while in use" is granted
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) -> grantLocation()
            else -> update { it.copy(locationDisclosure = LocationRequest.ALL_THE_TIME) }
        }
    }

    override fun acceptLocationDisclosure() {
        val request = ui.value.locationDisclosure ?: return
        update { it.copy(locationDisclosure = null) }
        when (request) {
            LocationRequest.WHILE_IN_USE ->
                locationRequest.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            LocationRequest.ALL_THE_TIME -> backgroundLocationRequest.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
    }

    override fun dismissLocationDisclosure() = update { it.copy(locationDisclosure = null) }

    /**
     * Wi-Fi trust rules only work in the background with location "Allow all the time" and
     * location switched on. Without them the service sees no SSID/BSSID (fail-safe: tunnel on).
     */
    private fun computeLocationHint(rules: List<Rule>): LocationHint? {
        val needed = rules.any { it.kind == Kind.WIFI && it.tunnel == null && (it.ssid != null || it.bssids.isNotEmpty()) }
        if (!needed) return null
        return when {
            !getSystemService(LocationManager::class.java).isLocationEnabled -> LocationHint.LOCATION_OFF
            !granted(Manifest.permission.ACCESS_FINE_LOCATION) || !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ->
                LocationHint.NEED_ALWAYS
            else -> null
        }
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------ appearance

    override fun setThemeMode(mode: ThemeMode) {
        themePreference.mode = mode
        update { it.copy(themeMode = mode) }
    }

    override fun setAutoPortalLogin(enabled: Boolean) {
        updateRules(onDone = { ok -> if (!ok) show(Message.SaveFailed) }) { file ->
            if (file.autoPortalLogin == enabled) null else file.copy(autoPortalLogin = enabled)
        }
    }

    override fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            // no app info screen on this device
        }
    }

    override fun openVpnSettings() {
        try {
            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            // no system VPN settings activity on this device
        }
    }

    override fun exportRules() {
        createRulesBackup.launch(RULES_BACKUP_NAME)
    }

    override fun importRules() {
        openRulesBackup.launch(arrayOf("application/json", "text/plain", "*/*"))
    }

    override fun confirmImportRules() {
        val file = retained.pendingRulesImport ?: return
        retained.pendingRulesImport = null
        update { it.copy(confirmRulesImport = false) }
        runIo {
            val saved = try {
                rulesStore.save(file)
                true
            } catch (_: IOException) {
                false
            }
            postMain {
                if (saved) {
                    WgasVpnService.send(this, Command.Reload)
                    refresh()
                    show(Message.RulesImported(file.rules.size))
                } else {
                    show(Message.RulesBackupFailed)
                }
            }
        }
    }

    override fun dismissImportRules() {
        retained.pendingRulesImport = null
        update { it.copy(confirmRulesImport = false) }
    }

    // ------------------------------------------------------------ full backup (new phone)

    /** Export needs the screen lock: the file carries every private key. */
    /** "Export everything": choose between the password file and the QR transfer. */
    override fun chooseExport() = update { it.copy(backup = BackupDialog.ExportChoice, message = null) }

    /** "Import everything": choose between the password file and the QR transfer. */
    override fun chooseImport() = update { it.copy(backup = BackupDialog.ImportChoice, message = null) }

    override fun exportBackup() {
        update { it.copy(backup = null) }
        confirmIdentity { update { it.copy(backup = BackupDialog.ExportPassword, message = null) } }
    }

    override fun chooseBackupPassword(password: String) {
        if (ui.value.backup != BackupDialog.ExportPassword || !BackupCrypto.isAcceptablePassword(password)) return
        retained.exportPassword = password
        update { it.copy(backup = null) }
        createFullBackup.launch(BACKUP_NAME)
    }

    private fun exportBackupTo(uri: Uri) {
        val password = retained.exportPassword
        retained.exportPassword = null
        if (password == null) {
            show(Message.BackupFailed(BackupFailure.READ_WRITE))
            return
        }
        update { it.copy(backup = BackupDialog.Working, message = null) }
        runIo {
            val msg: Message = try {
                when (val collected = collectBackup()) {
                    is Collected.Failed -> collected.message
                    is Collected.Ok -> {
                        val backup = collected.backup
                        val payload = BackupCodec.encode(backup)
                        val blob = try {
                            BackupCrypto.seal(payload, password)
                        } finally {
                            payload.fill(0)
                        }
                        val written = contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(blob)
                            true
                        } ?: false
                        if (written) {
                            Message.BackupExported(backup.tunnels.size, backup.rules.rules.size)
                        } else {
                            Message.BackupFailed(BackupFailure.READ_WRITE)
                        }
                    }
                }
            } catch (_: IOException) {
                Message.BackupFailed(BackupFailure.READ_WRITE)
            } catch (_: SecurityException) {
                Message.BackupFailed(BackupFailure.READ_WRITE)
            }
            postMain {
                update { it.copy(backup = null) }
                show(msg)
            }
        }
    }

    /** Everything on this phone, or why it cannot be backed up. Call off the main thread. */
    private fun collectBackup(): Collected {
        val rules = (rulesStore.load() as? RulesCodec.Result.Ok)?.file
            ?: return Collected.Failed(Message.BackupFailed(BackupFailure.READ_WRITE))
        val tunnels = mutableListOf<BackupCodec.Tunnel>()
        for (name in tunnelStore.names()) {
            when (val loaded = tunnelStore.load(name)) {
                is TunnelStore.Loaded.Ok -> tunnels += BackupCodec.Tunnel(name, loaded.config)
                TunnelStore.Loaded.Missing -> Unit
                TunnelStore.Loaded.Unreadable ->
                    return Collected.Failed(Message.BackupFailed(BackupFailure.TUNNEL_UNREADABLE, name))
            }
        }
        return Collected.Ok(BackupCodec.Backup(tunnels, rules))
    }

    override fun importBackup() {
        update { it.copy(backup = null) }
        openFullBackup.launch(arrayOf("*/*"))
    }

    private fun importBackupFrom(uri: Uri) {
        runIo {
            val blob = try {
                contentResolver.openInputStream(uri)?.use { it.readAtMost(MAX_BACKUP_BYTES + 1) }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            postMain {
                when {
                    blob == null -> show(Message.BackupFailed(BackupFailure.READ_WRITE))
                    blob.size > MAX_BACKUP_BYTES || !BackupCrypto.looksLikeBackup(blob) ->
                        show(Message.BackupFailed(BackupFailure.NOT_A_BACKUP))
                    else -> {
                        retained.clearBackup()
                        retained.backupBlob = blob
                        update { it.copy(backup = BackupDialog.ImportPassword(), message = null) }
                    }
                }
            }
        }
    }

    /** Decrypts and checks the selected backup; nothing is written before the user confirms. */
    override fun openBackup(password: String) {
        val blob = retained.backupBlob ?: return
        if (ui.value.backup !is BackupDialog.ImportPassword) return
        update { it.copy(backup = BackupDialog.Working) }
        runIo {
            val outcome: BackupOpen = try {
                decodeAndPrepare(BackupCrypto.open(blob, password))
            } catch (_: BackupCrypto.WrongPassword) {
                BackupOpen.WrongPassword
            } catch (_: BackupCrypto.Unsupported) {
                BackupOpen.Failed(BackupFailure.NEWER_VERSION)
            } catch (_: BackupCrypto.OpenException) {
                BackupOpen.Failed(BackupFailure.NOT_A_BACKUP)
            }
            postMain { showOpenOutcome(outcome) }
        }
    }

    /** Decodes decrypted backup bytes (and wipes them) and checks them against this phone. */
    private fun decodeAndPrepare(plain: ByteArray): BackupOpen {
        val decoded = try {
            BackupCodec.decode(plain)
        } finally {
            plain.fill(0)
        }
        return when (decoded) {
            is BackupCodec.Result.Failed -> BackupOpen.Failed(
                when (decoded.code) {
                    BackupCodec.Code.UNSUPPORTED_VERSION -> BackupFailure.NEWER_VERSION
                    BackupCodec.Code.TOO_MANY_TUNNELS -> BackupFailure.TOO_MANY_TUNNELS
                    else -> BackupFailure.INVALID_CONTENT
                },
            )
            is BackupCodec.Result.Ok -> prepareBackupImport(decoded.backup)
        }
    }

    private fun showOpenOutcome(outcome: BackupOpen) {
        when (outcome) {
            BackupOpen.WrongPassword -> update { it.copy(backup = BackupDialog.ImportPassword(wrong = true)) }
            is BackupOpen.Failed -> {
                retained.clearBackup()
                update { it.copy(backup = null) }
                show(Message.BackupFailed(outcome.reason))
            }
            is BackupOpen.Ready -> {
                retained.clearBackup()
                retained.pendingBackup = outcome.backup
                update { it.copy(backup = outcome.dialog) }
            }
        }
    }

    // ------------------------------------------------------------ QR transfer (phone to phone)

    /** New phone: a one-time key pair; its public half is shown as a QR code for the old phone. */
    override fun receiveTransfer() {
        val keyPair = TransferCrypto.newKeyPair()
        retained.clearBackup()
        retained.transferKey = keyPair
        val text = TransferQr.keyText(TransferCrypto.encodePublic(keyPair.public as ECPublicKey))
        update { it.copy(backup = BackupDialog.ReceiveKey(text), message = null) }
    }

    /** New phone: collect the old phone's data codes (the key dialog stays open behind the scanner). */
    override fun scanTransfer() {
        if (retained.transferKey == null || ui.value.backup !is BackupDialog.ReceiveKey) return
        transferScan.launch(Intent(this, QrCaptureActivity::class.java).putExtra(QrCaptureActivity.EXTRA_TRANSFER, true))
    }

    private fun openTransfer(blob: ByteArray) {
        val keyPair = retained.transferKey ?: return
        update { it.copy(backup = BackupDialog.Working) }
        runIo {
            val outcome: BackupOpen = try {
                decodeAndPrepare(TransferCrypto.open(blob, keyPair))
            } catch (_: TransferCrypto.WrongKey) {
                BackupOpen.Failed(BackupFailure.OTHER_RECEIVE_CODE)
            } catch (_: TransferCrypto.Invalid) {
                BackupOpen.Failed(BackupFailure.INVALID_CONTENT)
            }
            postMain { showOpenOutcome(outcome) }
        }
    }

    /** Old phone: with many tunnels the file is recommended first (a long series of codes). */
    override fun sendTransfer() {
        runIo {
            val count = tunnelStore.names().size
            postMain {
                val next = if (count > TransferQr.RECOMMENDED_MAX_TUNNELS) BackupDialog.QrManyTunnels else BackupDialog.SendIntro
                update { it.copy(backup = next, message = null) }
            }
        }
    }

    override fun sendTransferAnyway() = update { it.copy(backup = BackupDialog.SendIntro) }

    /** After the explanation: screen lock, then the camera for the new phone's receive code. */
    override fun scanReceiveCode() {
        update { it.copy(backup = null) }
        startSendTransfer()
    }

    /** Like the file export, sending every private key needs the screen lock first. */
    private fun startSendTransfer() {
        confirmIdentity {
            keyScan.launch(
                ScanOptions()
                    .setCaptureActivity(QrCaptureActivity::class.java)
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setBeepEnabled(false)
                    .setOrientationLocked(false)
                    .setPrompt(getString(R.string.transfer_scan_key_prompt)),
            )
        }
    }

    private fun sendTo(scanned: String) {
        val receiverKey = TransferQr.parseKey(scanned)
        if (receiverKey == null) {
            show(Message.BackupFailed(BackupFailure.NOT_A_RECEIVE_CODE))
            return
        }
        update { it.copy(backup = BackupDialog.Working, message = null) }
        runIo {
            val result: Any = when (val collected = collectBackup()) {
                is Collected.Failed -> collected.message
                is Collected.Ok -> {
                    val payload = BackupCodec.encode(collected.backup)
                    try {
                        TransferQr.frames(TransferCrypto.seal(payload, receiverKey))
                            ?: Message.BackupFailed(BackupFailure.TOO_LARGE_FOR_QR)
                    } catch (_: TransferCrypto.Invalid) {
                        Message.BackupFailed(BackupFailure.NOT_A_RECEIVE_CODE)
                    } finally {
                        payload.fill(0)
                    }
                }
            }
            postMain {
                if (result is List<*>) {
                    update { it.copy(backup = BackupDialog.SendCodes(result.filterIsInstance<String>())) }
                } else {
                    update { it.copy(backup = null) }
                    show(result as Message)
                }
            }
        }
    }

    /**
     * Checks the decrypted backup against this phone: tunnels with the same name are replaced,
     * others are kept, so the total must stay within MAX_TUNNELS. Rules replace the current
     * ones; a rule may refer to a tunnel of this phone or of the backup.
     */
    private fun prepareBackupImport(backup: BackupCodec.Backup): BackupOpen {
        val existing = tunnelStore.names()
        val incoming = backup.tunnels.map { it.name }
        val all = existing + incoming
        if (all.size > MAX_TUNNELS) return BackupOpen.Failed(BackupFailure.TOO_MANY_TUNNELS)
        val file = backup.rules
        val fatal = validate(file.rules, file.settings(all, lockdown = false)).filter {
            it.code != ConfigError.Code.RULE_TUNNEL_MISSING && it.code != ConfigError.Code.DEFAULT_TUNNEL_MISSING
        }
        if (fatal.isNotEmpty()) return BackupOpen.Failed(BackupFailure.INVALID_CONTENT)
        val default = file.defaultTunnel?.takeIf { it in all } ?: incoming.firstOrNull() ?: existing.firstOrNull()
        val resolved = backup.copy(rules = file.copy(defaultTunnel = default))
        return BackupOpen.Ready(
            resolved,
            BackupDialog.ImportConfirm(incoming, incoming.filter { it in existing }.toSet(), file.rules.size),
        )
    }

    override fun confirmBackupImport() {
        val backup = retained.pendingBackup ?: return
        val dialog = ui.value.backup as? BackupDialog.ImportConfirm ?: return
        retained.pendingBackup = null
        update { it.copy(backup = BackupDialog.Working) }
        runIo {
            val ok = try {
                for (t in backup.tunnels) tunnelStore.save(t.name, t.config)
                rulesStore.save(backup.rules)
                true
            } catch (_: IOException) {
                false
            }
            postMain {
                update { it.copy(backup = null) }
                // A replaced tunnel that is running restarts with its new configuration
                for (name in dialog.replaced) WgasVpnService.send(this, Command.TunnelChanged(name))
                WgasVpnService.send(this, Command.Reload)
                refresh()
                show(
                    if (ok) {
                        Message.BackupImported(backup.tunnels.size, backup.rules.rules.size)
                    } else {
                        Message.BackupFailed(BackupFailure.READ_WRITE)
                    },
                )
            }
        }
    }

    override fun dismissBackup() {
        if (ui.value.backup == BackupDialog.Working) return
        retained.clearBackup()
        update { it.copy(backup = null) }
    }

    /** A dialog survives rotation only together with the in-memory data it belongs to. */
    private fun restoreBackupDialog(): BackupDialog? = when (val d = retained.backupDialog) {
        BackupDialog.ExportPassword -> d
        is BackupDialog.ImportPassword -> d.takeIf { retained.backupBlob != null }
        is BackupDialog.ImportConfirm -> d.takeIf { retained.pendingBackup != null }
        is BackupDialog.ReceiveKey -> d.takeIf { retained.transferKey != null }
        is BackupDialog.SendCodes, BackupDialog.QrManyTunnels, BackupDialog.SendIntro,
        BackupDialog.ExportChoice, BackupDialog.ImportChoice -> d
        // The running job reports to the destroyed activity: start over
        BackupDialog.Working, null -> null
    }

    /**
     * Asks for the screen lock (fingerprint, face or PIN/pattern/password) before [onSuccess].
     * Without a screen lock nothing is exported: there would be no way to check who asks.
     */
    private fun confirmIdentity(onSuccess: () -> Unit) {
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            show(Message.BackupFailed(BackupFailure.NO_SCREEN_LOCK))
            return
        }
        val prompt = BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.backup_auth_title))
            .setSubtitle(getString(R.string.backup_auth_subtitle))
            .allowScreenLock()
            .build()
        prompt.authenticate(
            CancellationSignal(),
            mainExecutor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (!isDestroyed) onSuccess()
                }
                // Errors (cancelled, too many attempts) are shown by the system prompt itself
            },
        )
    }

    private fun BiometricPrompt.Builder.allowScreenLock(): BiometricPrompt.Builder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            allowScreenLockApi29()
        }

    @Suppress("DEPRECATION")
    private fun BiometricPrompt.Builder.allowScreenLockApi29(): BiometricPrompt.Builder = setDeviceCredentialAllowed(true)

    override fun clearLog() {
        runIo {
            val live = ServiceState.log
            if (live != null) {
                live.clear()
            } else {
                EventLog(File(filesDir, "events.log")).clear()
            }
            postMain { refresh() }
        }
    }

    override fun openAppLanguage() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", packageName, null)))
        } catch (_: ActivityNotFoundException) {
            // no system app-locale activity on this device
        }
    }

    private fun exportRulesTo(uri: Uri) {
        runIo {
            val ok = try {
                val loaded = rulesStore.load() as? RulesCodec.Result.Ok
                val json = loaded?.let { RulesCodec.encode(it.file) }
                if (json == null) {
                    false
                } else {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        true
                    } ?: false
                }
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            postMain { show(if (ok) Message.RulesExported else Message.RulesBackupFailed) }
        }
    }

    private fun importRulesFrom(uri: Uri) {
        runIo {
            val prepared = try {
                val raw = contentResolver.openInputStream(uri)?.use { it.readAtMost(RulesCodec.MAX_CHARS + 1) }
                val text = raw?.let { String(it, Charsets.UTF_8) }
                val parsed = text?.let { RulesCodec.decode(it) } as? RulesCodec.Result.Ok
                val file = parsed?.file
                if (file == null) {
                    null
                } else {
                    val tunnels = tunnelStore.names()
                    val settings = file.settings(tunnels, lockdown = false)
                    // Tolerate missing tunnels from another device; adjust defaultTunnel if absent locally
                    val fatal = validate(file.rules, settings).filter {
                        it.code != ConfigError.Code.RULE_TUNNEL_MISSING && it.code != ConfigError.Code.DEFAULT_TUNNEL_MISSING
                    }
                    if (fatal.isNotEmpty()) {
                        null
                    } else {
                        val currentDefault = (rulesStore.load() as? RulesCodec.Result.Ok)?.file?.defaultTunnel
                        val resolvedDefault = when {
                            file.defaultTunnel != null && file.defaultTunnel in tunnels -> file.defaultTunnel
                            currentDefault != null && currentDefault in tunnels -> currentDefault
                            else -> tunnels.firstOrNull()
                        }
                        file.copy(defaultTunnel = resolvedDefault)
                    }
                }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            postMain {
                if (prepared != null) {
                    retained.pendingRulesImport = prepared
                    update { it.copy(confirmRulesImport = true) }
                } else {
                    show(Message.RulesBackupFailed)
                }
            }
        }
    }

    override fun removeKeepalive(tunnel: String) {
        runIo {
            val res = try {
                val loaded = tunnelStore.load(tunnel) as? TunnelStore.Loaded.Ok ?: return@runIo
                val stripped = TunnelImport.stripKeepalive(loaded.config.toWgQuickString())
                when (val parsed = TunnelImport.parse(stripped)) {
                    is TunnelImport.Result.Ok -> {
                        tunnelStore.save(tunnel, parsed.config)
                        Message.TunnelSaved(tunnel, parsed.warnings)
                    }
                    is TunnelImport.Result.Failed -> null
                }
            } catch (_: IOException) {
                null
            }
            postMain {
                if (res != null) {
                    WgasVpnService.send(this, Command.TunnelChanged(tunnel))
                    refresh()
                    show(res)
                } else {
                    show(Message.SaveFailed)
                }
            }
        }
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

    // ------------------------------------------------------------ tunnels

    override fun importFile() = openConf.launch(arrayOf("*/*"))

    override fun importQr() {
        qrScan.launch(
            ScanOptions()
                .setCaptureActivity(QrCaptureActivity::class.java)
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .setPrompt(getString(R.string.qr_prompt)),
        )
    }

    override fun importClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val parsed = TunnelImport.parse(text)
        // Clear the clipboard only when it actually held a WireGuard config or private key
        if (parsed is TunnelImport.Result.Ok || text.contains("PrivateKey", ignoreCase = true)) {
            cm.clearPrimaryClip()
        }
        importParsed(parsed, suggested = null)
    }

    private fun importFrom(uri: Uri) {
        runIo {
            val name = displayName(uri)
            val text = try {
                contentResolver.openInputStream(uri)?.use { input ->
                    String(input.readAtMost(TunnelImport.MAX_BYTES + 1), Charsets.UTF_8)
                }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
            postMain {
                if (text == null) {
                    show(Message.ImportFailed(TunnelImport.Failure.READ_FAILED, null))
                } else {
                    importText(text, name)
                }
            }
        }
    }

    private fun importText(text: String, suggested: String?) = importParsed(TunnelImport.parse(text), suggested)

    private fun importParsed(r: TunnelImport.Result, suggested: String?) {
        when (r) {
            is TunnelImport.Result.Failed -> show(Message.ImportFailed(r.failure, r.detail))
            is TunnelImport.Result.Ok -> {
                val keepalive = r.warnings.filterIsInstance<TunnelImport.Warning.KeepaliveSet>().firstOrNull()
                if (keepalive != null) {
                    retained.pendingImport = PendingImport(r, suggested)
                    update { it.copy(keepaliveImport = KeepaliveImportState(keepalive.seconds)) }
                } else {
                    persistImported(r, suggested)
                }
            }
        }
    }

    override fun confirmKeepaliveImport(removeKeepalive: Boolean) {
        val pending = retained.pendingImport
        retained.pendingImport = null
        update { it.copy(keepaliveImport = null) }
        if (pending == null) return
        if (!removeKeepalive) {
            persistImported(pending.result, pending.suggested)
            return
        }
        val stripped = TunnelImport.stripKeepalive(pending.result.config.toWgQuickString())
        when (val parsed = TunnelImport.parse(stripped)) {
            is TunnelImport.Result.Ok -> persistImported(parsed, pending.suggested)
            is TunnelImport.Result.Failed -> show(Message.ImportFailed(parsed.failure, parsed.detail))
        }
    }

    override fun dismissKeepaliveImport() {
        retained.pendingImport = null
        update { it.copy(keepaliveImport = null) }
    }

    private fun persistImported(r: TunnelImport.Result.Ok, suggested: String?) {
        runIo {
            val existing = tunnelStore.names()
            if (existing.size >= MAX_TUNNELS) {
                postMain { show(Message.TooManyTunnels) }
                return@runIo
            }
            val name = uniqueTunnelName(suggested?.let { TunnelImport.suggestName(it) } ?: "wg", existing)
            val msg = try {
                tunnelStore.save(name, r.config)
                rulesStore.update { f -> if (f.defaultTunnel == null) f.copy(defaultTunnel = name) else null }
                Message.Imported(name, r.warnings)
            } catch (_: IOException) {
                Message.ImportFailed(TunnelImport.Failure.INVALID_CONFIG, null)
            }
            postMain { afterTunnelChange(msg) }
        }
    }

    override fun makeDefault(name: String) {
        updateRules(onDone = { ok -> if (!ok) show(Message.SaveFailed) }) { file ->
            if (file.defaultTunnel == name) null else file.copy(defaultTunnel = name)
        }
    }

    override fun delete(name: String) {
        runIo {
            tunnelStore.delete(name)
            try {
                rulesStore.update { f ->
                    if (f.defaultTunnel == name) f.copy(defaultTunnel = tunnelStore.names().firstOrNull()) else null
                }
            } catch (_: IOException) {
            }
            postMain { afterTunnelChange(Message.Deleted(name)) }
        }
    }

    override fun edit(name: String) {
        runIo {
            val loaded = tunnelStore.load(name)
            postMain {
                if (loaded is TunnelStore.Loaded.Ok) {
                    val state = EditorState.open(name, loaded.config.toWgQuickString())
                    retained.editor = state
                    update { it.copy(editor = state, message = null) }
                } else {
                    show(Message.ImportFailed(TunnelImport.Failure.INVALID_CONFIG, name))
                }
            }
        }
    }

    override fun updateEditor(state: EditorState) {
        retained.editor = state
        update { it.copy(editor = state) }
    }

    override fun closeEditor() {
        retained.editor = null
        update { it.copy(editor = null) }
    }

    override fun openSettings() = update { it.copy(settings = true, message = null) }
    override fun closeSettings() = update { it.copy(settings = false) }

    /** Opens the repository in the browser; the app itself makes no network connection. */
    override fun openSourceCode() = openInBrowser(SOURCE_URL)

    /** Hands a fixed https link to the browser; the app itself makes no network connection. */
    private fun openInBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            // no browser installed: nothing to do
        }
    }

    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        ""
    }

    /** Same checks as an import; a new name renames the tunnel and every reference to it. */
    override fun saveTunnel(oldName: String, newName: String, text: String) {
        val editor = ui.value.editor ?: return
        if (editor.saving) return
        val renamed = newName != oldName
        if (!isValidTunnelName(newName)) {
            updateEditor(editor.copy(nameError = true))
            return
        }
        when (val r = TunnelImport.parse(text)) {
            is TunnelImport.Result.Failed ->
                updateEditor(editor.copy(failure = r.failure, failureDetail = r.detail, nameError = false))
            is TunnelImport.Result.Ok -> {
                updateEditor(editor.copy(saving = true, failure = null, failureDetail = null, nameError = false))
                runIo {
                    var nameConflict = false
                    val msg = try {
                        val saved = tunnelStore.saveOrRename(oldName, newName, r.config)
                        if (!saved) {
                            nameConflict = true
                            null
                        } else {
                            if (renamed) {
                                rulesStore.update { f ->
                                    f.copy(
                                        defaultTunnel = if (f.defaultTunnel == oldName) newName else f.defaultTunnel,
                                        rules = f.rules.map { rule -> if (rule.tunnel == oldName) rule.copy(tunnel = newName) else rule },
                                    )
                                }
                            }
                            Message.TunnelSaved(newName, r.warnings)
                        }
                    } catch (_: IOException) {
                        null
                    }
                    postMain {
                        val current = ui.value.editor
                        if (nameConflict) {
                            if (current != null) updateEditor(current.copy(nameError = true, saving = false))
                        } else if (msg == null) {
                            if (current != null) updateEditor(current.copy(failure = TunnelImport.Failure.READ_FAILED, saving = false))
                        } else {
                            retained.editor = null
                            update { it.copy(editor = null) }
                            WgasVpnService.send(this, Command.TunnelChanged(oldName, newName))
                            refresh()
                            show(msg)
                        }
                    }
                }
            }
        }
    }

    private fun afterTunnelChange(m: Message) {
        WgasVpnService.send(this, Command.Reload)
        refresh()
        show(m)
    }

    // ------------------------------------------------------------ rules

    /**
     * Saves a trusted network rule. For Wi-Fi, runs a one-shot foreground scan so additional
     * frequency bands and neighbouring access points of the same network can be included at once.
     */
    override fun saveTrusted(rule: Rule) {
        val ssid = rule.ssid
        if (rule.kind == Kind.WIFI && rule.tunnel == null && ssid != null) {
            runIo {
                val extra = groupMatchingAps(ssid, rule.security, WifiScanner.read(this), rule.bssids)
                postMain {
                    if (extra.isNotEmpty()) {
                        update { it.copy(apPicker = ApPickerState(rule, extra)) }
                    } else {
                        persistTrustedRule(rule)
                    }
                }
            }
            return
        }
        persistTrustedRule(rule)
    }

    override fun confirmApPicker(selected: Set<Mac>) {
        val picker = ui.value.apPicker ?: return
        update { it.copy(apPicker = null) }
        val merged = picker.rule.copy(bssids = mergeBssids(picker.rule.bssids, selected))
        persistTrustedRule(merged)
    }

    override fun dismissApPicker() = update { it.copy(apPicker = null) }

    private fun persistTrustedRule(rule: Rule) {
        if (validate(listOf(rule), DecideSettings(defaultTunnel = null, tunnels = emptySet())).isNotEmpty()) {
            show(Message.SaveFailed)
            return
        }
        var addedAp = false
        var tooMany = false
        updateRules(
            onDone = { ok ->
                if (tooMany) {
                    show(Message.TooManyRules)
                } else {
                    show(
                        when {
                            !ok -> Message.SaveFailed
                            addedAp -> Message.AccessPointAdded(rule.name)
                            else -> Message.Saved(rule.name)
                        },
                    )
                }
            },
            transform = { file ->
                val rules = file.rules
                val at = rules.indexOfFirst { it.name.equals(rule.name, ignoreCase = true) }
                if (at < 0 && rules.size >= MAX_RULES) {
                    tooMany = true
                    return@updateRules null
                }
                addedAp = at >= 0
                val updated = if (at >= 0) rules.mapIndexed { i, r -> if (i == at) rule else r } else rules + rule
                file.copy(rules = updated)
            },
        )
    }

    override fun startLearning(name: String) {
        runIo {
            val loaded = rulesStore.load() as? RulesCodec.Result.Ok ?: return@runIo
            val rule = loaded.file.rules.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return@runIo
            val scanned = WifiScanner.read(this)
            postMain {
                ServiceState.startLearning(rule) ?: return@postMain
                ServiceState.feedLearningIfaces(ifaces)
                ServiceState.feedLearningScan(scanned)
            }
        }
    }

    override fun scanLearningNow() {
        ServiceState.feedLearningIfaces(ifaces)
        runIo {
            val scanned = WifiScanner.read(this)
            postMain { ServiceState.feedLearningScan(scanned) }
        }
    }

    override fun applyLearning() {
        val session = ServiceState.learningSnapshot() ?: return
        val found = session.found
        if (found.isEmpty()) {
            ServiceState.stopLearning()
            return
        }
        updateRules(
            onDone = { ok ->
                ServiceState.stopLearning()
                show(if (ok) Message.AccessPointsLearned(session.ruleName, found.size) else Message.SaveFailed)
            },
            transform = { file ->
                val at = file.rules.indexOfFirst { it.name.equals(session.ruleName, ignoreCase = true) }
                if (at < 0) return@updateRules null
                val target = file.rules[at]
                val merged = target.copy(bssids = mergeBssids(target.bssids, found))
                if (validate(listOf(merged), DecideSettings(defaultTunnel = null, tunnels = emptySet())).isNotEmpty()) {
                    return@updateRules null
                }
                file.copy(rules = file.rules.mapIndexed { i, r -> if (i == at) merged else r })
            },
        )
    }

    override fun cancelLearning() = ServiceState.stopLearning()

    override fun moveRule(name: String, delta: Int) {
        updateRules(onDone = { ok -> if (!ok) show(Message.SaveFailed) }) { file ->
            val rules = file.rules.toMutableList()
            val index = rules.indexOfFirst { it.name.equals(name, ignoreCase = true) }
            val target = index + delta
            if (index !in rules.indices || target !in rules.indices) return@updateRules null
            rules.add(target, rules.removeAt(index))
            file.copy(rules = rules)
        }
    }

    override fun editRule(name: String) {
        runIo {
            val loaded = rulesStore.load() as? RulesCodec.Result.Ok ?: return@runIo
            val r = loaded.file.rules.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return@runIo
            val tunnels = tunnelStore.names().sorted()
            postMain {
                val defaultHost = r.tlsPin?.let { TlsPin.parse(it)?.endpoint() } ?: r.gatewayIp.orEmpty()
                update {
                    it.copy(
                        ruleEditor = RuleEditorState(r.name, RuleForm.of(r), tunnels, tlsHost = defaultHost),
                        message = null,
                    )
                }
            }
        }
    }

    override fun newRule() {
        runIo {
            val loaded = rulesStore.load() as? RulesCodec.Result.Ok ?: return@runIo
            val taken = loaded.file.rules.map { it.name.lowercase() }.toSet()
            val name = generateSequence(1) { it + 1 }.map { "rule-$it" }.first { it !in taken }
            val tunnels = tunnelStore.names().sorted()
            postMain {
                val activeGw = ifaces.firstOrNull { it.carriesTraffic }?.gatewayIp.orEmpty()
                update {
                    it.copy(
                        ruleEditor = RuleEditorState(null, RuleForm(name = name), tunnels, tlsHost = activeGw),
                        message = null,
                    )
                }
            }
        }
    }

    override fun updateRuleForm(form: RuleForm) = update {
        val editor = it.ruleEditor ?: return@update it
        it.copy(ruleEditor = editor.copy(form = form, scanNote = null))
    }

    override fun scanApsForRuleEditor() {
        val editor = ui.value.ruleEditor ?: return
        var form = editor.form
        // If SSID is still empty, prefill from the currently connected Wi-Fi
        if (form.ssid.isEmpty()) {
            val activeWifi = ifaces.firstOrNull { it.kind == Kind.WIFI && it.ssid != null }
            val activeSsid = activeWifi?.ssid
            if (activeWifi != null && activeSsid != null) {
                form = form.copy(
                    ssid = activeSsid,
                    security = form.security ?: activeWifi.security?.takeIf { it.isProtected },
                    gatewayIp = form.gatewayIp.ifEmpty { activeWifi.gatewayIp.orEmpty() },
                )
            }
        }
        if (form.ssid.isEmpty()) {
            update { it.copy(ruleEditor = editor.copy(scanNote = RuleEditorState.ScanNote.NoSsid)) }
            return
        }
        val currentMacs = form.bssids.split('\n', '\r', ',', ';')
            .map { it.trim() }.filter { it.isNotEmpty() }
            .mapNotNull { Mac.parse(it, allowPrefix = true) }
        val activeBssid = ifaces.firstOrNull {
            it.kind == Kind.WIFI && it.ssid == form.ssid && it.security?.isProtected == true &&
                (form.security == null || it.security == form.security)
        }?.bssid?.takeIf { b -> currentMacs.none { it.matches(b) } }
        val baseForm = form
        runIo {
            val groups = groupMatchingAps(baseForm.ssid, baseForm.security, WifiScanner.read(this), currentMacs)
            val discovered = (groups.map { it.mac } + listOfNotNull(activeBssid)).distinct()
            postMain {
                val current = ui.value.ruleEditor ?: return@postMain
                if (discovered.isEmpty()) {
                    update { it.copy(ruleEditor = current.copy(form = baseForm, scanNote = RuleEditorState.ScanNote.NoneFound)) }
                } else {
                    val merged = mergeBssids(currentMacs, discovered)
                    val updatedForm = baseForm.copy(bssids = merged.joinToString("\n"))
                    update {
                        it.copy(
                            ruleEditor = current.copy(
                                form = updatedForm,
                                scanNote = RuleEditorState.ScanNote.Added(discovered.size),
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun updateTlsHost(host: String) = update {
        val editor = it.ruleEditor ?: return@update it
        it.copy(ruleEditor = editor.copy(tlsHost = host, tlsError = null))
    }

    override fun probeTlsPin() {
        val editor = ui.value.ruleEditor ?: return
        val endpoint = TlsPin.parseEndpoint(editor.tlsHost)
        if (endpoint == null) {
            update { it.copy(ruleEditor = editor.copy(tlsError = TlsProbeError.INVALID_HOST)) }
            return
        }
        val targetIface = ifaces.firstOrNull { it.kind == editor.form.kind && it.carriesTraffic }
            ?: ifaces.firstOrNull { it.kind == editor.form.kind }
            ?: ifaces.firstOrNull { it.carriesTraffic }
        val net = targetIface?.let { watcher.networkFor(it.handle) }
        if (net == null) {
            update { it.copy(ruleEditor = editor.copy(tlsError = TlsProbeError.NO_NETWORK)) }
            return
        }
        val (host, port) = endpoint
        update { it.copy(ruleEditor = editor.copy(tlsProbing = true, tlsError = null)) }
        runIo {
            val result = TlsProber.fetchPin(net, host, port) { sock ->
                WgasVpnService.instance?.protectSocket(sock)
            }
            postMain {
                update { state ->
                    val current = state.ruleEditor ?: return@update state
                    when (result) {
                        is TlsProber.FetchResult.Ok -> state.copy(
                            ruleEditor = current.copy(
                                form = current.form.copy(tlsPin = result.pin.format()),
                                tlsHost = result.pin.endpoint(),
                                tlsProbing = false,
                                tlsError = null,
                            ),
                        )
                        TlsProber.FetchResult.Unreachable -> state.copy(
                            ruleEditor = current.copy(tlsProbing = false, tlsError = TlsProbeError.UNREACHABLE),
                        )
                        TlsProber.FetchResult.TlsFailed -> state.copy(
                            ruleEditor = current.copy(tlsProbing = false, tlsError = TlsProbeError.TLS_FAILED),
                        )
                    }
                }
            }
        }
    }

    override fun saveRule(originalName: String?, form: RuleForm) {
        val editor = ui.value.ruleEditor ?: return
        if (editor.saving) return
        update { it.copy(ruleEditor = editor.copy(saving = true)) }
        runIo {
            var tooMany = false
            var invalidErrors: Set<RuleForm.Error>? = null
            var savedName: String? = null
            val tunnels = tunnelStore.names()
            val ok = try {
                rulesStore.update { file ->
                    val current = file.rules
                    val idx = originalName?.let { orig -> current.indexOfFirst { it.name.equals(orig, ignoreCase = true) } }
                    if (originalName != null && (idx == null || idx < 0)) return@update null
                    if (originalName == null && current.size >= MAX_RULES) {
                        tooMany = true
                        return@update null
                    }
                    val others = current.filterIndexed { i, _ -> i != idx }.map { it.name }
                    when (val r = form.toRule(others, tunnels)) {
                        is RuleForm.Result.Invalid -> {
                            invalidErrors = r.errors
                            null
                        }
                        is RuleForm.Result.Ok -> {
                            savedName = r.rule.name
                            val updated = if (idx == null) {
                                current + r.rule
                            } else {
                                current.mapIndexed { i, old -> if (i == idx) r.rule else old }
                            }
                            file.copy(rules = updated)
                        }
                    }
                }
            } catch (_: IOException) {
                false
            }
            postMain {
                val current = ui.value.ruleEditor
                val errs = invalidErrors
                val finalName = savedName
                when {
                    errs != null -> if (current != null) update { it.copy(ruleEditor = current.copy(form = form, errors = errs, saving = false)) }
                    tooMany -> {
                        if (current != null) update { it.copy(ruleEditor = current.copy(saving = false)) }
                        show(Message.TooManyRules)
                    }
                    ok && finalName != null -> {
                        WgasVpnService.send(this, Command.Reload)
                        refresh()
                        update { it.copy(ruleEditor = null) }
                        show(Message.Saved(finalName))
                    }
                    else -> {
                        if (current != null) update { it.copy(ruleEditor = current.copy(saving = false)) }
                        show(Message.SaveFailed)
                    }
                }
            }
        }
    }

    override fun closeRuleEditor() = update { it.copy(ruleEditor = null) }

    override fun deleteRule(name: String) {
        updateRules(onDone = { ok -> if (!ok) show(Message.SaveFailed) }) { file ->
            val filtered = file.rules.filterNot { it.name.equals(name, ignoreCase = true) }
            if (filtered.size == file.rules.size) return@updateRules null
            file.copy(rules = filtered)
        }
    }

    private fun updateRules(
        onDone: ((Boolean) -> Unit)? = null,
        transform: (RulesCodec.RulesFile) -> RulesCodec.RulesFile?,
    ) {
        runIo {
            val changed = try {
                rulesStore.update(transform)
            } catch (_: IOException) {
                false
            }
            postMain {
                if (changed) {
                    WgasVpnService.send(this, Command.Reload)
                    refresh()
                }
                onDone?.invoke(changed)
            }
        }
    }

    // ------------------------------------------------------------ state

    /** Rebuilds the screen state off the main thread from the stores, log and latest networks. */
    private fun refresh() {
        runIo {
            val loaded = rulesStore.load()
            val tunnels = tunnelStore.names()
            val entries = (ServiceState.log ?: EventLog(File(filesDir, "events.log"))).all()
            postMain {
                val file = (loaded as? RulesCodec.Result.Ok)?.file ?: RulesCodec.RulesFile()
                val failed = loaded as? RulesCodec.Result.Failed
                val settings = file.settings(tunnels, lockdown = false)
                val pinsOk = ServiceState.tlsPinsOk
                val enriched = ifaces.map { f ->
                    val ok = pinsOk[f.handle]
                    if (ok.isNullOrEmpty()) f else f.copy(tlsPinsOk = ok)
                }
                update {
                    it.copy(
                        defaultTunnel = file.defaultTunnel,
                        autoPortalLogin = file.autoPortalLogin,
                        rules = file.rules,
                        locationHint = computeLocationHint(file.rules),
                        log = entries,
                        network = CurrentNetworkState(
                            networks = enriched.map { f -> NetworkItem(classify(f, file.rules, settings), suggestForNetwork(f, file.rules)) },
                            tunnels = tunnels,
                            rulesError = failed?.let { e -> e.code.name to e.path },
                            locationGranted = granted(Manifest.permission.ACCESS_FINE_LOCATION),
                            securityReadable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                        ),
                    )
                }
            }
        }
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

    /** Reads at most [limit] bytes (InputStream.readNBytes(int) is API 33+). */
    private fun java.io.InputStream.readAtMost(limit: Int): ByteArray {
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

    private companion object {
        const val SOURCE_URL = "https://github.com/benerages/wg-autoswitch-android"
        const val RULES_BACKUP_NAME = "wg-autoswitch-rules.json"
        const val BACKUP_NAME = "wg-autoswitch-backup.wgas"
        const val BACKUP_MIME = "application/octet-stream"
        /** 16 tunnels and 32 rules compress to a few KiB; anything near this is not a backup. */
        const val MAX_BACKUP_BYTES = 1024 * 1024
        /** Same scrims as androidx' defaults; only visible with 3-button navigation. */
        val LIGHT_NAV_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_NAV_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

        const val KEY_TAB = "tab"
        const val KEY_SETTINGS = "settings"
        const val KEY_DISCLOSURE = "disclosure"
        const val KEY_RULE_EDITOR = "rule_editor"
        const val KEY_RULE_ORIGINAL_NAME = "rule_original_name"
        const val KEY_RULE_TUNNELS = "rule_tunnels"
        const val KEY_RULE_ERRORS = "rule_errors"
        const val KEY_RULE_NAME = "rule_name"
        const val KEY_RULE_KIND = "rule_kind"
        const val KEY_RULE_TUNNEL = "rule_tunnel"
        const val KEY_RULE_SSID = "rule_ssid"
        const val KEY_RULE_BSSIDS = "rule_bssids"
        const val KEY_RULE_SECURITY = "rule_security"
        const val KEY_RULE_DNS = "rule_dns"
        const val KEY_RULE_GATEWAY = "rule_gateway"
        const val KEY_RULE_DHCP = "rule_dhcp"
        const val KEY_RULE_TLS_PIN = "rule_tls_pin"
        const val KEY_RULE_TLS_HOST = "rule_tls_host"
    }
}

internal data class PendingImport(val result: TunnelImport.Result.Ok, val suggested: String?)

/** The current tunnels and rules for a backup, or the message why there is none. */
internal sealed interface Collected {
    data class Ok(val backup: BackupCodec.Backup) : Collected
    data class Failed(val message: Message) : Collected
}

/** Result of decrypting and checking a full backup (off the main thread). */
internal sealed interface BackupOpen {
    data object WrongPassword : BackupOpen
    data class Failed(val reason: BackupFailure) : BackupOpen
    data class Ready(val backup: BackupCodec.Backup, val dialog: BackupDialog.ImportConfirm) : BackupOpen
}

/** Survives configuration changes in-process without writing private keys into Binder IPC. */
internal class MainRetainedState : ViewModel() {
    var editor: EditorState? = null
    var pendingImport: PendingImport? = null
    var pendingRulesImport: RulesCodec.RulesFile? = null

    /** Full backup: password between the dialog and the file picker, the encrypted file, the decrypted content. */
    var exportPassword: String? = null
    var backupBlob: ByteArray? = null
    var pendingBackup: BackupCodec.Backup? = null
    var backupDialog: BackupDialog? = null
    /** QR transfer: the new phone's one-time key pair while its receive code is shown. */
    var transferKey: KeyPair? = null

    fun clearBackup() {
        transferKey = null
        exportPassword = null
        backupBlob = null
        pendingBackup = null
        backupDialog = null
    }

    override fun onCleared() {
        editor = null
        pendingImport = null
        pendingRulesImport = null
        clearBackup()
    }
}
