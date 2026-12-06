package ch.wgautoswitch.android.service

import android.os.Handler
import android.os.Looper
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

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<(Engine.Snapshot?) -> Unit>()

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
}

/** Counters of the running tunnel; [lastHandshakeMillis] is epoch millis or null if none yet. */
data class TunnelStats(val tunnel: String, val rxBytes: Long, val txBytes: Long, val lastHandshakeMillis: Long?)

/** Commands from the UI, the tile and notification actions. */
sealed interface Command {
    data object Start : Command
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
}
