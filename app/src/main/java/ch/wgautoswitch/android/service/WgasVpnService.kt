package ch.wgautoswitch.android.service

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import ch.wgautoswitch.android.net.NetworkWatcher
import ch.wgautoswitch.android.net.TlsProber
import ch.wgautoswitch.android.service.Engine.Failure
import ch.wgautoswitch.android.service.Engine.Timer
import ch.wgautoswitch.android.service.EventLog.ErrorCode
import ch.wgautoswitch.android.store.RulesCodec
import ch.wgautoswitch.android.store.RulesStore
import ch.wgautoswitch.android.store.TunnelStore
import ch.wgautoswitch.android.tile.WgasTileService
import ch.wgautoswitch.decide.ConfigError
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Target
import ch.wgautoswitch.decide.TlsPin
import ch.wgautoswitch.decide.netFingerprint
import ch.wgautoswitch.decide.ruleMatches
import ch.wgautoswitch.decide.validate
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import java.io.File
import java.io.IOException
import java.net.Socket
import java.util.EnumMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * WgasVpnService – VpnService and foreground service in one (A8, A9).
 *
 * It extends the tunnel library's GoBackend.VpnService instead of copying GoBackend:
 * GoBackend then builds the WireGuard interface on THIS service instance, while BLOCK is
 * built here with establish() on the same instance. Android replaces an existing VPN
 * interface only once the new one is up, so BLOCK ↔ ON is gapless. No reflection, no
 * copied JNI glue.
 *
 * Threading: one HandlerThread; the thread sleeps until Android reports a network event
 * or a timer the engine set after an event fires. No polling, no wake locks.
 */
class WgasVpnService : GoBackend.VpnService(), Engine.Effects {

    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private lateinit var backend: GoBackend
    private lateinit var rulesStore: RulesStore
    private lateinit var tunnelStore: TunnelStore
    private lateinit var log: EventLog
    private lateinit var alarmManager: AlarmManager

    private val fdLock = Any()
    private var engine: Engine? = null
    private var watcher: NetworkWatcher? = null
    private var blockFd: ParcelFileDescriptor? = null
    private var wgTunnel: NamedTunnel? = null
    private var lastRulesValid = true
    private var wifiHidden = false
    private var lastNotified: Engine.Snapshot? = null
    private var portalAlertShown = false
    private val stallTracker = TunnelStallTracker(SystemClock::elapsedRealtime)
    private var stallAlertShown = false
    private var lastStallFingerprint: Long? = null
    private val stallCheckRunnable = Runnable { evaluateStall(readStats(), backgroundCheck = true) }
    @Volatile
    private var unlockReceiverRegistered = false
    @Volatile
    private var stopping = false
    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (stopping) return
            when (intent?.action) {
                Intent.ACTION_USER_PRESENT -> handler.post {
                    if (!stopping) {
                        engine?.checkDeadlines()
                        engine?.onDeviceUnlocked()
                    }
                }
                Intent.ACTION_SCREEN_ON -> handler.post {
                    if (!stopping) engine?.checkDeadlines()
                }
            }
        }
    }
    private val timers = EnumMap<Timer, Runnable>(Timer::class.java)
    private val mainHandler = Handler(android.os.Looper.getMainLooper())
    private lateinit var probeExecutor: ExecutorService
    private var rawIfaces: List<Iface> = emptyList()
    private val tlsOk = HashMap<Long, MutableSet<String>>()
    private val tlsInFlight = HashMap<Long, MutableSet<String>>()
    private val tlsFailures = HashMap<Long, MutableMap<String, Int>>()
    private data class CachedStore(val loaded: RulesCodec.Result, val tunnels: Set<String>)
    private var cachedStore: CachedStore? = null

    override fun onCreate() {
        super.onCreate()                       // completes GoBackend's service future with this instance
        instance = this
        thread = HandlerThread("wgas").apply { start() }
        handler = Handler(thread.looper)
        probeExecutor = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "wgas-tls").apply { isDaemon = true }
        }
        backend = GoBackend(applicationContext)
        alarmManager = getSystemService(AlarmManager::class.java)
        rulesStore = RulesStore(this)
        tunnelStore = TunnelStore(this)
        log = EventLog(File(filesDir, "events.log"))
        ServiceState.log = log
        Notifications.ensureChannel(this)
        for (t in Timer.entries) timers[t] = Runnable { engine?.onTimer(t) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_KEEP) {
            if (stopping) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            if (!foreground) goForeground()     // new process: this start replaced the restart
            command(Command.Keep)
            return START_STICKY
        }
        if (intent?.action == ACTION_TIMER) {
            if (stopping) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            goForeground()
            val timer = Timer.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_TIMER) }
            command(if (timer != null) Command.TimerFired(timer) else Command.Keep)
            return START_STICKY
        }
        goForeground()
        val command = when (intent?.action) {
            ACTION_STOP -> Command.Stop
            ACTION_PAUSE_1H -> Command.Pause(60 * 60_000L)
            ACTION_RESUME -> Command.Resume
            ACTION_PORTAL_LOGIN -> Command.PortalLogin
            // Android starts the Always-on VPN app with this action: after boot, and whenever the
            // Always-on setting changes while no VPN interface is up
            android.net.VpnService.SERVICE_INTERFACE -> {
                alwaysOnSeen = true
                Command.AlwaysOnStart
            }
            else -> Command.Start               // our own start, or a restart by the system (null)
        }
        command(command)
        return START_STICKY
    }

    /**
     * Whether WG-AutoSwitch is the Always-on VPN. Only the running VpnService can ask
     * Android; without it, the system neither restarts protection after a reboot nor after
     * an app update. null: not known yet.
     */
    fun alwaysOnEnabled(): Boolean? {
        if (stopping) return null
        sampleVpnMode()
        handler.post(::applyLockdownChange)
        return alwaysOnSeen
    }

    /** Android's "Block connections without VPN" for this app (not the app's own strict mode). */
    fun lockdownEnabled(): Boolean? {
        if (stopping) return null
        sampleVpnMode()
        handler.post(::applyLockdownChange)
        return lockdownSeen
    }

    /*
     * Android answers isAlwaysOn() and isLockdownEnabled() only while this app's VPN interface
     * is up (VpnManagerService.getVpnIfOwner needs a running VPN). With the tunnel off on a
     * trusted network both read false, whatever the setting. So both are read while BLOCK or
     * the tunnel is up and kept for the time in between.
     */
    @Volatile private var alwaysOnSeen: Boolean? = null
    @Volatile private var lockdownSeen: Boolean? = null

    private fun interfaceUp(): Boolean = synchronized(fdLock) { blockFd != null } || wgTunnel != null

    private fun sampleVpnMode() {
        if (!interfaceUp()) return
        alwaysOnSeen = isAlwaysOn
        lockdownSeen = isLockdownEnabled
    }

    /** The lockdown setting the engine last decided with. */
    private var lockdownUsed = false

    /** Lets the engine decide again if "Block connections without VPN" changed since its last decision. */
    private fun applyLockdownChange() {
        if (!stopping && (lockdownSeen == true) != lockdownUsed) engine?.reload()
    }

    /**
     * "Block connections without VPN" can be switched while the pass-through interface is up on a
     * trusted network. Android does not start the service then, and all traffic is blocked until
     * the engine turns the tunnel on. Newer Android versions (checked: 16) replace the VPN network
     * for the change, which this app sees as the owner of the VPN. Older ones (checked: 10) do
     * not: there it is noticed with the next decision or when the app is opened.
     */
    private val ownVpnCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (stopping) return
            sampleVpnMode()
            applyLockdownChange()
        }
    }
    private var ownVpnWatched = false

    private fun watchOwnVpn(on: Boolean) {
        if (on == ownVpnWatched) return
        ownVpnWatched = on
        val cm = getSystemService(ConnectivityManager::class.java)
        if (on) {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(request, ownVpnCallback, handler)
        } else {
            cm.unregisterNetworkCallback(ownVpnCallback)
        }
    }

    /**
     * The Always-on setting changed while no VPN interface was up (tunnel off on a trusted
     * network). Whether "Block connections without VPN" came with it can only be read with an
     * interface up: raise BLOCK for a moment, read it, then let the engine decide again – under
     * lockdown it must keep the tunnel on, or nothing gets through. If it stays off, BLOCK
     * gives way to the pass-through interface (see [settleOff]).
     */
    private fun recheckVpnMode(e: Engine) {
        if (interfaceUp()) {
            e.reload()
            return
        }
        val wasOff = engineOff
        val failed = block() != null
        engineOff = wasOff                      // the probe is not the engine's request
        if (failed) return
        val probe = synchronized(fdLock) { blockFd }
        sampleVpnMode()
        e.reload()
        // Only if the engine still wants OFF: had it asked for BLOCK or a tunnel and that
        // failed, the probe's BLOCK is all the protection there is until its retry
        if (engineOff && synchronized(fdLock) { blockFd } === probe) settleOff()
    }

    /** The engine's last request was off(); false once it asks for BLOCK or a tunnel, even if that fails. */
    private var engineOff = false

    /** Runs [c] on the service thread. */
    fun command(c: Command) {
        handler.post {
            if (c == Command.Start || c == Command.AlwaysOnStart) stopping = false
            val startedNow = startsEngine(c, running = engine != null, stopping = stopping)
            if (startedNow) ensureStarted()
            val e = engine
            when (c) {
                Command.Start, Command.Keep -> Unit
                Command.AlwaysOnStart -> if (!startedNow && e != null) recheckVpnMode(e)
                // A new engine has no timer yet, it decides by itself after debouncing
                is Command.TimerFired -> if (!startedNow && !stopping) e?.onTimer(c.timer)
                Command.Stop -> {
                    stopping = true
                    e?.stop()
                    shutdown()
                }
                is Command.Pause -> e?.pause(c.durationMs)
                Command.Resume -> e?.resume()
                is Command.Manual -> e?.manual(if (c.on) Target.ON else Target.OFF, c.tunnel)
                Command.Auto -> e?.auto()
                Command.PortalLogin -> e?.allowPortalLogin(Engine.PORTAL_LOGIN_MS)
                Command.Reload -> {
                    cachedStore = null
                    tlsInFlight.clear()
                    tlsFailures.clear()
                    probeNeededTls(rawIfaces)
                    e?.onNetworks(enrichWithTls(rawIfaces))
                    e?.reload()
                }
                Command.RefreshNetworks -> {
                    watcher?.let {
                        it.stop()
                        it.start()
                    }
                    tlsInFlight.clear()
                    tlsFailures.clear()
                    e?.reload()
                }
                is Command.TunnelChanged -> {
                    cachedStore = null
                    e?.tunnelChanged(c.oldName, c.newName)
                }
                Command.Reconnect -> e?.reconnect()
            }
        }
    }

    /**
     * Byte counters and last handshake of the running tunnel, delivered on the main thread.
     * Only called by the UI while the tunnel list is visible (guideline: frugal).
     */
    fun statistics(onResult: (TunnelStats?) -> Unit) {
        handler.post {
            val result = readStats()
            evaluateStall(result, backgroundCheck = false)
            mainHandler.post { onResult(result) }
        }
    }

    private fun readStats(): TunnelStats? {
        val t = wgTunnel ?: return null
        return try {
            val s = backend.getStatistics(t)
            val handshake = s.peers().mapNotNull { k -> s.peer(k)?.latestHandshakeEpochMillis() }
                .filter { ms -> ms > 0 }.maxOrNull()
            TunnelStats(t.name, s.totalRx(), s.totalTx(), handshake)
        } catch (_: Exception) {
            null
        }
    }

    private fun resetStallTracking() {
        handler.removeCallbacks(stallCheckRunnable)
        stallTracker.reset(readStats())
        updateStall(null, notify = false)
        if (!stopping && wgTunnel != null) {
            handler.postDelayed(stallCheckRunnable, TunnelStallTracker.BACKGROUND_CHECK_MS)
        }
    }

    private fun clearStallTracking() {
        handler.removeCallbacks(stallCheckRunnable)
        stallTracker.clear()
        lastStallFingerprint = null
        updateStall(null, notify = false)
    }

    private fun evaluateStall(stats: TunnelStats?, backgroundCheck: Boolean) {
        val stall = stallTracker.observe(stats, rawIfaces, backgroundCheck)
        updateStall(stall, notify = backgroundCheck)
    }

    private fun updateStall(stall: TunnelStall?, notify: Boolean) {
        ServiceState.publishStall(stall)
        val wantAlert = !stopping && stall != null && stall.onValidatedWifi
        if (wantAlert && notify && !stallAlertShown) {
            stallAlertShown = true
            Notifications.showStallAlert(this)
        } else if (!wantAlert && stallAlertShown) {
            stallAlertShown = false
            Notifications.cancelStallAlert(this)
        }
    }

    /** Protects a socket opened by the UI (e.g. TLS pin capture while the VPN is active). */
    fun protectSocket(socket: Socket) {
        protect(socket)
    }

    private fun ensureStarted() {
        if (engine != null) return
        cachedStore = null
        val e = Engine(this, ::engineInputs, log, SystemClock::elapsedRealtime, System::currentTimeMillis, ::isDeviceUnlocked)
        engine = e
        e.start()
        watchOwnVpn(true)
        watcher = NetworkWatcher(this, handler) { list ->
            rawIfaces = list
            noteHiddenWifi(list)
            ServiceState.feedLearningIfaces(list)
            pruneTlsCaches(list)
            e.onNetworks(enrichWithTls(list))
            if (wgTunnel != null) {
                val fp = netFingerprint(list)
                if (fp != lastStallFingerprint) {
                    lastStallFingerprint = fp
                    resetStallTracking()
                }
            }
            probeNeededTls(list)
        }.also { it.start() }
    }

    private fun pruneTlsCaches(list: List<Iface>) {
        val handles = list.mapTo(HashSet()) { it.handle }
        val changed = tlsOk.keys.retainAll(handles)
        tlsInFlight.keys.retainAll(handles)
        tlsFailures.keys.retainAll(handles)
        if (changed) publishTlsPins()
    }

    private fun enrichWithTls(list: List<Iface>): List<Iface> = list.map { f ->
        val ok = tlsOk[f.handle]
        if (ok.isNullOrEmpty()) f else f.copy(tlsPinsOk = ok.toSet())
    }

    private fun publishTlsPins() {
        ServiceState.tlsPinsOk = tlsOk.mapValues { (_, v) -> v.toSet() }
    }

    /**
     * Runs a TLS certificate pin probe on [probeExecutor] only when a rule with a valid [TlsPin]
     * already matches an active interface in all other properties. Retries transient failures
     * up to [MAX_TLS_RETRIES] times with short backoff; never polls after verification succeeds.
     */
    private fun probeNeededTls(list: List<Iface>) {
        if (stopping || list.isEmpty() || probeExecutor.isShutdown) return
        val inp = inputs()
        val pinRules = inp.rules.mapNotNull { r ->
            val raw = r.tlsPin ?: return@mapNotNull null
            val parsed = TlsPin.parse(raw) ?: return@mapNotNull null
            Triple(r, raw, parsed)
        }
        if (pinRules.isEmpty()) return

        val relevant = list.filter { it.carriesTraffic }.ifEmpty { list }
        for (f in relevant) {
            val handle = f.handle
            val net = watcher?.networkFor(handle) ?: continue
            for ((rule, rawPin, parsed) in pinRules) {
                if (!ruleMatches(rule.copy(tlsPin = null), f)) continue
                if (tlsOk[handle]?.contains(rawPin) == true) continue
                val fails = tlsFailures[handle]?.get(rawPin) ?: 0
                if (fails > MAX_TLS_RETRIES) continue
                val inFlight = tlsInFlight.getOrPut(handle) { mutableSetOf() }
                if (!inFlight.add(rawPin)) continue
                try {
                    probeExecutor.execute {
                        val ok = TlsProber.verify(net, parsed) { sock -> protect(sock) }
                        handler.post {
                            if (stopping) return@post
                            tlsInFlight[handle]?.remove(rawPin)
                            if (rawIfaces.none { it.handle == handle }) return@post
                            if (ok) {
                                tlsFailures[handle]?.remove(rawPin)
                                tlsOk.getOrPut(handle) { mutableSetOf() } += rawPin
                                publishTlsPins()
                                engine?.onNetworks(enrichWithTls(rawIfaces))
                            } else {
                                val nextFail = (tlsFailures[handle]?.get(rawPin) ?: 0) + 1
                                tlsFailures.getOrPut(handle) { mutableMapOf() }[rawPin] = nextFail
                                if (nextFail <= MAX_TLS_RETRIES) {
                                    val delayMs = if (nextFail == 1) 5_000L else 15_000L
                                    handler.postDelayed({ if (!stopping) probeNeededTls(rawIfaces) }, delayMs)
                                }
                            }
                        }
                    }
                } catch (_: RejectedExecutionException) {
                    inFlight.remove(rawPin)
                }
            }
        }
    }

    /**
     * Without location "Allow all the time" (or with location switched off) Android hides
     * SSID/BSSID from this background service. The network then counts as unknown – safe,
     * but the user should know why the tunnel stays on at home. Logged once per occurrence.
     */
    private fun noteHiddenWifi(list: List<Iface>) {
        val hidden = list.any { it.kind == Kind.WIFI && (it.ssid == null || it.bssid == null) }
        if (hidden && !wifiHidden) {
            log.add(EventLog.Entry.Error(System.currentTimeMillis(), ErrorCode.WIFI_IDENTITY_HIDDEN, null))
        }
        wifiHidden = hidden
    }

    /** Cached in memory and invalidated on Reload / TunnelChanged; lockdown is read fresh while an interface is up. */
    private fun inputs(): Engine.Inputs {
        val store = cachedStore ?: CachedStore(rulesStore.load(), tunnelStore.names()).also { cachedStore = it }
        val loaded = store.loaded
        val file = (loaded as? RulesCodec.Result.Ok)?.file ?: RulesCodec.RulesFile()
        sampleVpnMode()
        val settings = file.settings(store.tunnels, lockdown = lockdownSeen == true)
        val errors = validate(file.rules, settings)
        // A rule referencing a deleted tunnel blocks matching networks in decide() rather than
        // invalidating every other rule (as promised in the tunnel deletion dialog).
        val fatal = errors.filter { it.code != ConfigError.Code.RULE_TUNNEL_MISSING }
        val valid = loaded is RulesCodec.Result.Ok && fatal.isEmpty()
        if (!valid && lastRulesValid) {
            log.add(EventLog.Entry.Error(System.currentTimeMillis(), ErrorCode.RULES_INVALID, (loaded as? RulesCodec.Result.Failed)?.path))
        }
        lastRulesValid = valid
        return Engine.Inputs(file.rules, settings, valid)
    }

    private fun engineInputs(): Engine.Inputs = inputs().also { lockdownUsed = lockdownSeen == true }

    private fun isDeviceUnlocked(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        val km = getSystemService(KeyguardManager::class.java)
        return pm.isInteractive && !km.isDeviceLocked
    }

    private fun setUnlockReceiver(active: Boolean) {
        synchronized(unlockReceiver) {
            if (active == unlockReceiverRegistered) return
            if (active) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_USER_PRESENT)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                ContextCompat.registerReceiver(
                    this,
                    unlockReceiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                unlockReceiverRegistered = true
            } else {
                unlockReceiverRegistered = false
                try {
                    unregisterReceiver(unlockReceiver)
                } catch (_: IllegalArgumentException) {
                    // already unregistered
                }
            }
        }
    }

    // ------------------------------------------------------------ Engine.Effects

    override fun block(allowPortalApp: Boolean): Failure? {
        engineOff = false
        if (android.net.VpnService.prepare(this) != null) return Failure(ErrorCode.VPN_NOT_PREPARED, null)
        val pfd = try {
            val builder = getBuilder()
                .setSession(BLOCK_SESSION)
                // Dummy addresses from the documentation ranges; routes for BOTH families
                .addAddress("192.0.2.1", 32)
                .addAddress("2001:db8::1", 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                // Fake DNS inside the TUN: lookups are swallowed like everything else
                .addDnsServer("192.0.2.53")
                .setMtu(1280)
                .setMetered(false)
                // Our own app may resolve and reach the WireGuard endpoint while BLOCK is up.
                // It sends nothing else (no telemetry); WireGuard's sockets are protected anyway.
                .addDisallowedApplication(packageName)
            if (allowPortalApp) {
                // Allow only Android's built-in captive-portal sign-in app through BLOCK so the
                // user can log in without lowering the kill switch for any other app.
                for (pkg in CAPTIVE_PORTAL_PACKAGES) {
                    try {
                        builder.addDisallowedApplication(pkg)
                    } catch (_: PackageManager.NameNotFoundException) {
                        // Not installed on this device/ROM
                    }
                }
            }
            builder.establish()
        } catch (e: Exception) {
            return Failure(ErrorCode.BLOCK_FAILED, e.javaClass.simpleName)
        } ?: return Failure(ErrorCode.VPN_NOT_PREPARED, null)
        // The blocking interface is active now – only then stop WireGuard and drop the old TUN
        stopWireGuard(keepService = true)
        replaceBlockFd(pfd)
        // Nobody reads this TUN: packets queue in the kernel and are dropped. No CPU, no wakeups.
        return null
    }

    override fun on(tunnel: String): Failure? {
        engineOff = false
        val config = when (val l = tunnelStore.load(tunnel)) {
            is TunnelStore.Loaded.Ok -> l.config
            else -> return Failure(ErrorCode.TUNNEL_UNREADABLE, tunnel)
        }
        val t = NamedTunnel(tunnel)
        try {
            backend.setState(t, Tunnel.State.UP, config)
        } catch (e: BackendException) {
            // Only this reason comes after establish(): WireGuard's interface had replaced BLOCK
            // and was closed again (e.g. the config's ListenPort is in use). Every other failure
            // leaves BLOCK untouched.
            val blockLost = e.reason == BackendException.Reason.GO_ACTIVATION_ERROR_CODE
            if (blockLost) replaceBlockFd(null)
            return Failure(ErrorCode.TUNNEL_START_FAILED, e.reason.name, blockLost)
        } catch (e: Exception) {
            return Failure(ErrorCode.TUNNEL_START_FAILED, e.javaClass.simpleName)
        }
        wgTunnel = t
        // WireGuard's interface replaced BLOCK; the old TUN can go
        replaceBlockFd(null)
        lastStallFingerprint = netFingerprint(rawIfaces)
        resetStallTracking()
        return null
    }

    override fun off() {
        if (stopping) {
            stopWireGuard(keepService = false)
            replaceBlockFd(null)
            engineOff = true
            return
        }
        // WireGuard is only ever stopped behind BLOCK (see stopWireGuard), then BLOCK goes too
        if (wgTunnel != null) {
            if (block() != null) stopWireGuard(keepService = true)
        }
        engineOff = true                        // after block() above, which clears it
        settleOff()
    }

    /** OFF: the pass-through interface while WG-AutoSwitch is the Always-on VPN, else none. */
    private fun settleOff() {
        replaceBlockFd(if (alwaysOnSeen == true) passThrough() else null)
    }

    /**
     * As the Always-on VPN, Android shows "Can't connect to always-on VPN" for as long as no VPN
     * interface is up – on a trusted network, with the tunnel off, that would be all the time.
     * So OFF keeps an interface that captures nothing:
     *  - routes only to its own documentation addresses, so all traffic goes past it over the
     *    network, as without VPN;
     *  - no DNS server, so netd uses the network's own (NetworkController::getNetworkForDnsLocked);
     *  - one address per family, or Android adds an unreachable default route for the other;
     *  - metered as the network below it.
     * It also keeps isAlwaysOn() readable. null if Android refused; OFF then has no interface.
     */
    private fun passThrough(): ParcelFileDescriptor? = try {
        getBuilder()
            .setSession(PASS_SESSION)
            .addAddress("192.0.2.2", 32)
            .addAddress("2001:db8::2", 128)
            .addRoute("192.0.2.2", 32)
            .addRoute("2001:db8::2", 128)
            .setMtu(1280)
            .setMetered(false)
            .establish()
    } catch (_: Exception) {
        null
    }

    private fun replaceBlockFd(next: ParcelFileDescriptor?) {
        val prev = synchronized(fdLock) {
            val old = blockFd
            blockFd = next
            old
        }
        prev?.closeQuietly()
    }

    override fun schedule(timer: Timer, delayMs: Long) {
        val r = timers.getValue(timer)
        handler.removeCallbacks(r)
        handler.postDelayed(r, delayMs)
        if (usesWakeupAlarm(timer)) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + delayMs,
                timerIntent(timer),
            )
        }
    }

    override fun cancel(timer: Timer) {
        handler.removeCallbacks(timers.getValue(timer))
        if (usesWakeupAlarm(timer)) {
            alarmManager.cancel(timerIntent(timer))
        }
    }

    private fun usesWakeupAlarm(timer: Timer): Boolean =
        timer == Timer.PAUSE_END || timer == Timer.PORTAL_END || timer == Timer.BACKOFF

    private fun timerIntent(timer: Timer): PendingIntent =
        PendingIntent.getForegroundService(
            this,
            TIMER_REQ_BASE + timer.ordinal,
            Intent(this, WgasVpnService::class.java)
                .setAction(ACTION_TIMER)
                .putExtra(EXTRA_TIMER, timer.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    override fun publish(s: Engine.Snapshot) {
        ServiceState.publish(s)
        setUnlockReceiver(!stopping && (s.autoPortalWaitingUnlock || s.pausedUntilElapsedMs != null || s.portalLoginActive))
        val wantAlert = !stopping && Notifications.wantsPortalAlert(s)
        if (wantAlert != portalAlertShown) {
            portalAlertShown = wantAlert
            if (wantAlert) Notifications.showPortalAlert(this) else Notifications.cancelPortalAlert(this)
        }
        if (Notifications.differs(lastNotified, s)) {
            lastNotified = s
            Notifications.update(this, s)
            TileService.requestListeningState(this, ComponentName(this, WgasTileService::class.java))
        }
    }

    // ------------------------------------------------------------ lifecycle

    /**
     * Stops WireGuard. Only called while the BLOCK interface is established.
     *
     * GoBackend calls stopSelf() when its tunnel goes down (and stopSelf is final). While a
     * VPN interface exists the system keeps the service bound, so it survives that call;
     * restarting ourselves right away makes it "started" again, so it also survives the
     * later switch to OFF, when no interface (and no binding) is left.
     */
    private fun stopWireGuard(keepService: Boolean) {
        val t = wgTunnel ?: return
        wgTunnel = null
        clearStallTracking()
        try {
            backend.setState(t, Tunnel.State.DOWN, null)
        } catch (_: Exception) {
            // already down
        }
        if (keepService && !stopping) {
            try {
                startService(Intent(this, WgasVpnService::class.java).setAction(ACTION_KEEP))
            } catch (_: IllegalStateException) {
                // Background start restriction on OEM ROMs if foreground promotion lapsed
            }
        }
    }

    /** Defensive API 35+ handler: stop cleanly if the OS ever signals a foreground-service timeout. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            super.onTimeout(startId, fgsType)
        }
        command(Command.Stop)
    }

    /** The user disconnected the VPN in the system settings, or another VPN took over. */
    override fun onRevoke() {
        stopping = true
        handler.post {
            log.add(EventLog.Entry.Error(System.currentTimeMillis(), ErrorCode.VPN_REVOKED, null))
            engine?.stop()
            shutdown()
        }
    }

    private fun cancelAllAlarms() {
        for (t in Timer.entries) {
            if (usesWakeupAlarm(t)) alarmManager.cancel(timerIntent(t))
        }
    }

    private fun shutdown() {
        stopping = true
        cancelAllAlarms()
        setUnlockReceiver(false)
        clearStallTracking()
        portalAlertShown = false
        Notifications.cancelPortalAlert(this)
        Notifications.cancelStallAlert(this)
        watchOwnVpn(false)
        watcher?.stop()
        watcher = null
        engine = null
        cachedStore = null
        rawIfaces = emptyList()
        tlsOk.clear()
        tlsInFlight.clear()
        tlsFailures.clear()
        ServiceState.tlsPinsOk = emptyMap()
        off()
        ServiceState.publish(null)
        TileService.requestListeningState(this, ComponentName(this, WgasTileService::class.java))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        cancelAllAlarms()
        setUnlockReceiver(false)
        stallAlertShown = false
        portalAlertShown = false
        Notifications.cancelPortalAlert(this)
        Notifications.cancelStallAlert(this)
        ServiceState.publishStall(null)
        handler.removeCallbacksAndMessages(null)
        handler.post {
            watchOwnVpn(false)
            watcher?.stop()
            watcher = null
            replaceBlockFd(null)
        }
        thread.quitSafely()
        try {
            thread.join(1_000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        probeExecutor.shutdownNow()
        replaceBlockFd(null)
        ServiceState.tlsPinsOk = emptyMap()
        if (instance === this) instance = null
        ServiceState.publish(null)
        TileService.requestListeningState(this, ComponentName(this, WgasTileService::class.java))
        super.onDestroy()                      // GoBackend turns WireGuard off and resets its future
    }

    /** This process called [goForeground]; main thread only. */
    private var foreground = false

    private fun goForeground() {
        foreground = true
        val n = Notifications.build(this, ServiceState.snapshot)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                startForeground(Notifications.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } catch (_: IllegalStateException) {
                // systemExempted refused (milestone 1 spike question) → specialUse fallback
                startForeground(Notifications.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } catch (_: SecurityException) {
                startForeground(Notifications.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }
        } else {
            startForeground(Notifications.ID, n)
        }
    }

    /** Minimal Tunnel for GoBackend: just a name (state changes are tracked by the engine). */
    private class NamedTunnel(private val name: String) : Tunnel {
        override fun getName(): String = name
        override fun onStateChange(newState: Tunnel.State) = Unit
    }

    private fun ParcelFileDescriptor.closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val BLOCK_SESSION = "WG-AutoSwitch (blocked)"
        private const val PASS_SESSION = "WG-AutoSwitch (tunnel off)"
        private val CAPTIVE_PORTAL_PACKAGES = listOf(
            "com.google.android.captiveportallogin",
            "com.android.captiveportallogin",
        )
        private const val ACTION_KEEP = "ch.wgautoswitch.android.KEEP"
        private const val ACTION_TIMER = "ch.wgautoswitch.android.TIMER"
        private const val EXTRA_TIMER = "timer"
        private const val TIMER_REQ_BASE = 100
        private const val MAX_TLS_RETRIES = 2
        const val ACTION_STOP = "ch.wgautoswitch.android.STOP"
        const val ACTION_PAUSE_1H = "ch.wgautoswitch.android.PAUSE_1H"
        const val ACTION_RESUME = "ch.wgautoswitch.android.RESUME"
        const val ACTION_PORTAL_LOGIN = "ch.wgautoswitch.android.PORTAL_LOGIN"

        @Volatile
        var instance: WgasVpnService? = null
            private set

        /** Sends [c] to the running service; starts it for [Command.Start]. Call from the foreground. */
        fun send(context: Context, c: Command) {
            val running = instance
            if (running != null && !running.stopping) {
                running.command(c)
            } else if (c == Command.Start) {
                context.startForegroundService(Intent(context, WgasVpnService::class.java))
            }
        }
    }
}
