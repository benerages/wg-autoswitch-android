package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Mac

/**
 * Which pinned TLS certificates are verified on which network. Pure bookkeeping, used only on the
 * service thread; the service runs the probes.
 *
 * Android keeps the same network when the phone roams to another access point of the same Wi-Fi,
 * so a verified pin says nothing about the new access point: it has to be verified again. Until
 * that probe ends the pin still counts, or every roam at a site with many access points would
 * interrupt all connections. The first failure, [DEADLINE_MS] without a result, or roaming again
 * before the result ends that; otherwise quick changes could keep an unverified network trusted.
 */
internal class TlsPinTracker {
    /** One running probe. Its result counts only while the tracker still waits for this very probe. */
    class Probe(val handle: Long, val pin: String)

    /** [changed]: the verified pins changed. [retryInMs]: when to try again, null for not at all. */
    data class Result(val changed: Boolean, val retryInMs: Long?)

    private class Net(var bssid: Mac?, var gatewayIp: String?) {
        val verified = mutableSetOf<String>()
        /** Subset of [verified] that needs another probe. */
        val stale = mutableSetOf<String>()
        val running = mutableMapOf<String, Probe>()
        val failures = mutableMapOf<String, Int>()
    }

    private val nets = HashMap<Long, Net>()

    /** Takes over the current networks. true if verified pins were dropped. */
    fun onNetworks(list: List<Iface>): Boolean {
        val handles = list.mapTo(HashSet()) { it.handle }
        var changed = nets.any { (handle, net) -> handle !in handles && net.verified.isNotEmpty() }
        nets.keys.retainAll(handles)
        for (f in list) {
            val net = nets.getOrPut(f.handle) { Net(f.bssid, f.gatewayIp) }
            // null is "not known right now" (hidden, or DHCP still running), not another access point
            val moved = differs(net.bssid, f.bssid) || differs(net.gatewayIp, f.gatewayIp)
            net.bssid = f.bssid ?: net.bssid
            net.gatewayIp = f.gatewayIp ?: net.gatewayIp
            if (moved) {
                if (net.verified.removeAll(net.stale)) changed = true
                net.stale.clear()
                net.stale += net.verified
                net.running.clear()
                net.failures.clear()
            }
        }
        return changed
    }

    private fun differs(old: Any?, new: Any?): Boolean = old != null && new != null && old != new

    /** Starts a probe, or null if none is needed, one is running, or it failed too often. */
    fun begin(handle: Long, pin: String): Probe? {
        val net = nets[handle] ?: return null
        if (pin in net.verified && pin !in net.stale) return null
        if (pin in net.running || (net.failures[pin] ?: 0) > RETRY_MS.size) return null
        return Probe(handle, pin).also { net.running[pin] = it }
    }

    /** null if [probe] is outdated: the network is gone, the phone roamed, or its time was up. */
    fun finish(probe: Probe, ok: Boolean): Result? {
        val net = nets[probe.handle] ?: return null
        if (net.running[probe.pin] !== probe) return null
        net.running.remove(probe.pin)
        net.stale -= probe.pin
        if (ok) {
            net.failures.remove(probe.pin)
            return Result(changed = net.verified.add(probe.pin), retryInMs = null)
        }
        val failures = (net.failures[probe.pin] ?: 0) + 1
        net.failures[probe.pin] = failures
        return Result(changed = net.verified.remove(probe.pin), retryInMs = RETRY_MS.getOrNull(failures - 1))
    }

    /** Forgets failures and running probes, so that every missing pin is tried again. */
    fun retryAll() {
        for (net in nets.values) {
            net.running.clear()
            net.failures.clear()
        }
    }

    fun clear() = nets.clear()

    fun verified(): Map<Long, Set<String>> =
        nets.filterValues { it.verified.isNotEmpty() }.mapValues { (_, net) -> net.verified.toSet() }

    fun withPins(list: List<Iface>): List<Iface> = list.map { f ->
        val pins = nets[f.handle]?.verified
        if (pins.isNullOrEmpty()) f else f.copy(tlsPinsOk = pins.toSet())
    }

    companion object {
        /**
         * Longest time a probe may take. TlsProber's own timeout (2.5 s) applies to each read, so a
         * server that answers byte by byte could stretch a probe, and with it the old trust.
         */
        const val DEADLINE_MS = 3_000L
        private val RETRY_MS = listOf(5_000L, 15_000L)
    }
}
