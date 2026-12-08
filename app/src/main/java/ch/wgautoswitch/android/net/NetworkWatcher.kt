package ch.wgautoswitch.android.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.markMobileBackup
import java.util.concurrent.ConcurrentHashMap

/**
 * Event-driven view of all non-VPN networks (A1, A7). No polling: Android calls us,
 * we rebuild the list and hand it to [onChange] on [handler]'s thread.
 *
 * Used by the "Current network" screen while it is visible (start/stop with the
 * activity) and, from milestone 3 on, by the service on its HandlerThread.
 *
 * Why a plain registerNetworkCallback and not the default-network callback: while our
 * own VPN runs, the default network IS the VPN and hides the Wi-Fi underneath.
 */
class NetworkWatcher(
    context: Context,
    private val handler: Handler,
    private val onChange: (List<Iface>) -> Unit,
) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)

    private class State(var caps: NetworkCapabilities? = null, var lp: LinkProperties? = null)

    // Accessed only on handler's thread (all callbacks are delivered there)
    private val networks = LinkedHashMap<Network, State>()
    private val byHandle = ConcurrentHashMap<Long, Network>()
    private var lastEmitted: List<Iface>? = null
    @Volatile
    private var registered = false

    /** Thread-safe lookup of the Android [Network] for an [Iface.handle] (e.g. for TLS pin probes). */
    fun networkFor(handle: Long): Network? = byHandle[handle]

    private val callback: ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+: SSID/BSSID only arrive with this flag (and the location permission)
            object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(network, caps, null)
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = update(network, null, lp)
                override fun onLost(network: Network) = lost(network)
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update(network, caps, null)
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = update(network, null, lp)
                override fun onLost(network: Network) = lost(network)
            }
        }

    @Synchronized
    fun start() {
        if (registered) return
        // Default request: INTERNET, NOT_VPN, TRUSTED, NOT_RESTRICTED – every transport
        val request = NetworkRequest.Builder().build()
        cm.registerNetworkCallback(request, callback, handler)
        registered = true
    }

    @Synchronized
    fun stop() {
        if (!registered) return
        registered = false
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
            // already unregistered
        }
        // Forget all state; on the handler's own thread at once, so a quick restart starts clean
        byHandle.clear()
        if (Looper.myLooper() == handler.looper) {
            networks.clear()
            lastEmitted = null
        } else {
            handler.post {
                networks.clear()
                lastEmitted = null
            }
        }
    }

    private fun update(network: Network, caps: NetworkCapabilities?, lp: LinkProperties?) {
        if (!registered) return
        val s = networks.getOrPut(network) { State() }
        byHandle[network.networkHandle] = network
        if (caps != null) s.caps = caps
        if (lp != null) s.lp = lp
        emit()
    }

    private fun lost(network: Network) {
        if (!registered) return
        networks.remove(network)
        byHandle.remove(network.networkHandle)
        emit()
    }

    private fun emit() {
        if (!registered) return
        val list = networks.mapNotNull { (net, s) ->
            val caps = s.caps ?: return@mapNotNull null
            IfaceReader.read(net, caps, s.lp, wifiInfo(caps))
        }
        val out = markMobileBackup(list)
        // Android fires onCapabilitiesChanged on every RSSI/link-speed tick; skip no-op updates
        if (out == lastEmitted) return
        lastEmitted = out
        onChange(out)
    }

    private fun wifiInfo(caps: NetworkCapabilities): WifiInfo? {
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            caps.transportInfo as? WifiInfo
        } else {
            // Android 10/11: transport info carries no WifiInfo yet; only one Wi-Fi is ever
            // connected there, so the global connection info belongs to this network.
            @Suppress("DEPRECATION")
            wifiManager?.connectionInfo
        }
    }
}
