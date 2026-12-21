package ch.wgautoswitch.android.service

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.VisibleAp
import java.util.concurrent.CopyOnWriteArraySet

/**
 * In-process hub between the service and its views (activity, tile, notification).
 * Everything runs in one process, so no IPC, no broadcasts, nothing exported.
 */
object ServiceState {
    /** Latest snapshot; null while the service is not running. */
    @Volatile
    var snapshot: Engine.Snapshot? = null
        private set

    @Volatile
    var log: EventLog? = null
        internal set

    /** Verified TLS pins per network handle, published by the service for the Status tab. */
    @Volatile
    var tlsPinsOk: Map<Long, Set<String>> = emptyMap()
        internal set

    /** Non-null while the active tunnel sends packets but receives no response (e.g. blocked UDP). */
    @Volatile
    var tunnelStall: TunnelStall? = null
        private set

    private val learner = ApLearner(SystemClock::elapsedRealtime)

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(Engine.Snapshot?) -> Unit>()
    private val learningListeners = CopyOnWriteArraySet<(ApLearner.Session?) -> Unit>()
    private val stallListeners = CopyOnWriteArraySet<(TunnelStall?) -> Unit>()

    internal fun publish(s: Engine.Snapshot?) {
        snapshot = s
        main.post { listeners.forEach { it(s) } }
    }

    /** Listeners are called on the main thread. Remove them in onStop – nothing runs when invisible. */
    fun observe(l: (Engine.Snapshot?) -> Unit) {
        listeners += l
        l(snapshot)
    }

    fun remove(l: (Engine.Snapshot?) -> Unit) {
        listeners -= l
    }

    internal fun publishStall(s: TunnelStall?) {
        if (tunnelStall == s) return
        tunnelStall = s
        main.post { stallListeners.forEach { it(s) } }
    }

    fun observeStall(l: (TunnelStall?) -> Unit) {
        stallListeners += l
        l(tunnelStall)
    }

    fun removeStall(l: (TunnelStall?) -> Unit) {
        stallListeners -= l
    }

    // ------------------------------------------------------------ AP learning session

    fun learningSnapshot(): ApLearner.Session? = learner.snapshot()

    fun startLearning(rule: Rule): ApLearner.Session? {
        val s = learner.start(rule)
        notifyLearning(s)
        return s
    }

    fun stopLearning() {
        learner.stop()
        notifyLearning(null)
    }

    fun feedLearningIfaces(ifaces: List<Iface>) {
        val before = learner.snapshot() ?: return
        val after = learner.observeIfaces(ifaces)
        if (after != before) notifyLearning(after)
    }

    fun feedLearningScan(scanned: List<VisibleAp>) {
        val before = learner.snapshot() ?: return
        val after = learner.observeScan(scanned)
        if (after != before) notifyLearning(after)
    }

    fun observeLearning(l: (ApLearner.Session?) -> Unit) {
        learningListeners += l
        l(learner.snapshot())
    }

    fun removeLearning(l: (ApLearner.Session?) -> Unit) {
        learningListeners -= l
    }

    private fun notifyLearning(s: ApLearner.Session?) {
        main.post { learningListeners.forEach { it(s) } }
    }
}

/** Counters of the running tunnel; [lastHandshakeMillis] is epoch millis or null if none yet. */
data class TunnelStats(val tunnel: String, val rxBytes: Long, val txBytes: Long, val lastHandshakeMillis: Long?)

/** Commands from the UI, the tile and notification actions. */
sealed interface Command {
    data object Start : Command
    /** Android started the service as the Always-on VPN (boot, or the setting changed). */
    data object AlwaysOnStart : Command
    data object Stop : Command
    data class Pause(val durationMs: Long) : Command
    data object Resume : Command
    /** [tunnel]: start this tunnel instead of the default (only with on = true). */
    data class Manual(val on: Boolean, val tunnel: String? = null) : Command
    /** End manual switching: automatic decisions apply again at once. */
    data object Auto : Command
    data object PortalLogin : Command
    /** Rules or tunnels changed. */
    data object Reload : Command
    /** Re-register the network watcher (e.g. after location permission was granted). */
    data object RefreshNetworks : Command
    /** A tunnel configuration was edited or renamed; restart if currently active. */
    data class TunnelChanged(val oldName: String, val newName: String = oldName) : Command
    /** Restart the active tunnel cleanly through BLOCK (e.g. fresh DNS resolution for DynDNS). */
    data object Reconnect : Command
    /** The wake-up alarm of an engine timer went off. */
    data class TimerFired(val timer: Engine.Timer) : Command
    /** Keeps the service started, see WgasVpnService.stopWireGuard. */
    data object Keep : Command
}

/**
 * Whether [c] has to start the engine first. A service that runs and is not stopping always has
 * one: Android may recreate the process for any start intent (an alarm, a notification action)
 * and then drops the restart that would have brought protection back.
 */
internal fun startsEngine(c: Command, running: Boolean, stopping: Boolean): Boolean = !running && when (c) {
    Command.Start, Command.AlwaysOnStart -> true
    Command.Stop -> false
    else -> !stopping
}
