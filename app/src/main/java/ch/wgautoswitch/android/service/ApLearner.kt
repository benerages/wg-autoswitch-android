package ch.wgautoswitch.android.service

import ch.wgautoswitch.decide.Iface
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.VisibleAp
import ch.wgautoswitch.decide.canBeTrusted
import ch.wgautoswitch.decide.groupMatchingAps
import ch.wgautoswitch.decide.mergeBssids
import ch.wgautoswitch.decide.ruleMatches

/**
 * Time-bounded learning mode for collecting additional access points / frequency bands of a
 * trusted Wi-Fi rule while walking through a building.
 *
 * Pure Kotlin without Android imports – unit-testable on the JVM. Never writes to rules.json
 * automatically: the user reviews and confirms the collected BSSIDs before saving.
 */
class ApLearner(private val clock: () -> Long) {

    data class Session(
        val ruleName: String,
        val ssid: String,
        val security: Security?,
        val gatewayIp: String?,
        val existingBssids: List<Mac>,
        /** Newly discovered BSSIDs / 5-octet prefixes not yet covered by [existingBssids]. */
        val found: List<Mac>,
        val endsAtElapsedMs: Long,
        val expired: Boolean,
    )

    private var active: Session? = null

    @Synchronized
    fun start(rule: Rule, durationMs: Long = DEFAULT_DURATION_MS): Session? {
        val ssid = rule.ssid ?: return null
        if (rule.kind != Kind.WIFI || rule.tunnel != null) return null
        val s = Session(
            ruleName = rule.name,
            ssid = ssid,
            security = rule.security,
            gatewayIp = rule.gatewayIp,
            existingBssids = rule.bssids,
            found = emptyList(),
            endsAtElapsedMs = clock() + durationMs,
            expired = false,
        )
        active = s
        return s
    }

    @Synchronized
    fun stop() {
        active = null
    }

    @Synchronized
    fun snapshot(): Session? {
        val s = active ?: return null
        if (!s.expired && clock() >= s.endsAtElapsedMs) {
            val ended = s.copy(expired = true)
            active = ended
            return ended
        }
        return s
    }

    /** Records matching BSSIDs from active network callbacks (strictly checks SSID, security & gateway). */
    @Synchronized
    fun observeIfaces(ifaces: List<Iface>): Session? {
        val s = snapshot() ?: return null
        if (s.expired) return s
        val matcher = Rule(
            name = s.ruleName,
            kind = Kind.WIFI,
            tunnel = null,
            ssid = s.ssid,
            security = s.security,
            gatewayIp = s.gatewayIp,
        )
        val candidates = ifaces.mapNotNull { f ->
            val b = f.bssid ?: return@mapNotNull null
            if (!canBeTrusted(f) || !ruleMatches(matcher, f)) return@mapNotNull null
            if (s.existingBssids.any { it.matches(b) }) return@mapNotNull null
            b
        }
        return addCandidates(s, candidates)
    }

    /** Records matching BSSIDs from a foreground Wi-Fi scan (same SSID + protected security). */
    @Synchronized
    fun observeScan(scanned: List<VisibleAp>): Session? {
        val s = snapshot() ?: return null
        if (s.expired) return s
        val groups = groupMatchingAps(s.ssid, s.security, scanned, s.existingBssids)
        return addCandidates(s, groups.map { it.mac })
    }

    private fun addCandidates(s: Session, candidates: List<Mac>): Session {
        if (candidates.isEmpty()) return s
        val merged = mergeBssids(s.found, candidates)
        if (merged == s.found) return s
        val updated = s.copy(found = merged)
        active = updated
        return updated
    }

    companion object {
        const val DEFAULT_DURATION_MS = 10 * 60_000L
    }
}
