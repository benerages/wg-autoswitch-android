package ch.wgautoswitch.decide

/*
 * Data model of the decision logic (ported from decide.h of the Windows version).
 *
 * Differences from Windows, as required by the project brief:
 *  - three states OFF / BLOCK / ON instead of "tunnel index or none"
 *  - the gateway MAC cannot be read on Android 10+; instead BSSID, security type,
 *    gateway IP, DHCP server and optionally a TLS check against a pinned certificate
 *  - DNS search domains are a list (LinkProperties.getDomains())
 *  - tunnels are referenced by name instead of by index
 *
 * No Android imports: the module is plain Kotlin and testable on the JVM.
 */

/** Target state of the service. */
enum class Target { OFF, BLOCK, ON }

/** Kind of network interface (corresponds to IfKind). */
enum class Kind { WIFI, ETHERNET, MOBILE, OTHER }

/**
 * Wi-Fi security type (from WifiInfo.getCurrentSecurityType(), API 31+).
 * OPEN, OWE ("Enhanced Open": encrypted but unauthenticated) and WEP do not count as
 * protected: anyone can set up such a network with the same SSID.
 */
enum class Security(val isProtected: Boolean) {
    OPEN(false), OWE(false), WEP(false),
    WPA2(true), WPA3(true), ENTERPRISE(true),
    UNKNOWN(false),
}

/** Frugal: OFF on trusted networks. Strict (system lockdown active): never OFF. */
enum class Mode { FRUGAL, STRICT }

/**
 * MAC address (6 octets) or BSSID prefix (4–5 octets, for mesh systems whose
 * access points differ only in the last positions).
 */
class Mac private constructor(private val octets: IntArray) {
    val isPrefix: Boolean get() = octets.size < 6
    val size: Int get() = octets.size

    /** true if [full] (6 octets) starts with this address or prefix. */
    fun matches(full: Mac): Boolean {
        if (full.octets.size != 6) return false
        for (i in octets.indices) if (octets[i] != full.octets[i]) return false
        return true
    }

    /** The first [n] octets as a prefix (n in 4..size). */
    fun prefix(n: Int): Mac {
        require(n in 4..octets.size)
        return Mac(octets.copyOf(n))
    }

    override fun equals(other: Any?): Boolean = other is Mac && octets.contentEquals(other.octets)
    override fun hashCode(): Int = octets.contentHashCode()
    override fun toString(): String = octets.joinToString(":") { it.toString(16).padStart(2, '0') }

    companion object {
        /**
         * "00:11:22:aa:bb:cc" or "00-11-22-AA-BB-CC" (like ParseMac).
         * With [allowPrefix] also 4 or 5 octets. Invalid → null.
         */
        fun parse(s: String, allowPrefix: Boolean = false): Mac? {
            val parts = s.split(':', '-')
            val okCount = if (allowPrefix) parts.size in 4..6 else parts.size == 6
            if (!okCount) return null
            val out = IntArray(parts.size)
            for ((i, p) in parts.withIndex()) {
                if (p.length != 2) return null
                val hi = hexVal(p[0])
                val lo = hexVal(p[1])
                if (hi < 0 || lo < 0) return null
                out[i] = hi * 16 + lo
            }
            return Mac(out)
        }

        private fun hexVal(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
    }
}

/**
 * Properties of an active network interface (corresponds to IfInfo).
 * The network layer (module net) fills them from NetworkCapabilities and LinkProperties.
 * Our own VPN networks (TRANSPORT_VPN) are filtered out there already (A7).
 *
 * @param handle         Network.getNetworkHandle(), only for the network key
 * @param carriesTraffic network has INTERNET, is not suspended and carries traffic
 *                       (mobile data as a pure backup next to Wi-Fi: false, A5)
 * @param validated      NET_CAPABILITY_VALIDATED
 * @param captive        NET_CAPABILITY_CAPTIVE_PORTAL
 * @param metered        Wi-Fi reported as metered (typically a phone's hotspot)
 * @param ssid           without quotes; null if unknown or redacted
 * @param bssid          null if unknown or redacted (02:00:00:00:00:00 → null)
 * @param tlsPinsOk      ids of pinned certificates whose check succeeded on this
 *                       network (empty if no check has run)
 */
data class Iface(
    val handle: Long,
    val kind: Kind,
    val carriesTraffic: Boolean = true,
    val validated: Boolean = true,
    val captive: Boolean = false,
    val metered: Boolean = false,
    val ssid: String? = null,
    val bssid: Mac? = null,
    val security: Security? = null,
    val dnsDomains: List<String> = emptyList(),
    val gatewayIp: String? = null,
    val dhcpServer: String? = null,
    val tlsPinsOk: Set<String> = emptySet(),
)

/**
 * Rule (corresponds to Rule or [network.<name>] in config.ini).
 * Every property given must match; the first matching rule wins.
 *
 * @param tunnel  name of the tunnel the network gets; null = trusted, no tunnel ("none")
 * @param bssids  one or more BSSIDs or BSSID prefixes (mesh); one of them must match
 * @param tlsPin  id of a pinned certificate (the check runs in the service)
 */
data class Rule(
    val name: String,
    val kind: Kind,
    val tunnel: String?,
    val ssid: String? = null,
    val bssids: List<Mac> = emptyList(),
    val security: Security? = null,
    val dnsSuffix: String? = null,
    val gatewayIp: String? = null,
    val dhcpServer: String? = null,
    val tlsPin: String? = null,
)

/**
 * General settings (corresponds to Config or "general").
 *
 * @param tunnels         names of all existing, valid tunnels
 * @param noNetworkOn     no_network = on: keep the tunnel up even without a network
 * @param mode            becomes STRICT automatically when isLockdownEnabled() is true
 * @param autoPortalLogin briefly pause protection (FRUGAL + unlocked device only) when a captive portal is detected
 */
data class Settings(
    val defaultTunnel: String?,
    val tunnels: Set<String>,
    val noNetworkOn: Boolean = false,
    val mode: Mode = Mode.FRUGAL,
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    val autoPortalLogin: Boolean = false,
) {
    companion object {
        const val DEFAULT_DEBOUNCE_MS = 2500L
    }
}

/** Reason for a decision – for display, notification and log. The app localises it. */
enum class Reason {
    /** All relevant networks trusted (frugal). */
    TRUSTED,
    /** At least one network untrusted or unknown. */
    UNTRUSTED,
    /** No network. */
    NO_NETWORK,
    /** Network or configuration state unclear (F4). */
    STATE_UNKNOWN,
    /** Networks want different tunnels → default tunnel (F5). */
    CONFLICT,
    /** Protection needed, but no (valid) tunnel available. */
    NO_TUNNEL,
    /** Captive portal: no tunnel possible until VALIDATED arrives. */
    CAPTIVE,
    /** Captive portal: the user allowed sign-in for a short time. */
    CAPTIVE_LOGIN,
    /** Strict mode: a trusted network still gets the tunnel. */
    STRICT_TRUSTED,
}

/** Classification of a single network, also used by the "Current network" screen. */
data class Verdict(
    val iface: Iface,
    /** Name of the matching rule or null. */
    val rule: String?,
    /** true = trusted (a rule with tunnel = none matches and the network may be trusted). */
    val trusted: Boolean,
    /** Wanted tunnel if not trusted (rule tunnel or default tunnel). */
    val wantTunnel: String?,
)

/**
 * Result (corresponds to Decision).
 * @param tunnel      with ON the tunnel to start, otherwise null
 * @param captiveHold tunnel held back because of a captive portal
 * @param failSafe    state could not be determined
 */
data class Decision(
    val target: Target,
    val tunnel: String?,
    val reason: Reason,
    val captiveHold: Boolean = false,
    val failSafe: Boolean = false,
    val verdicts: List<Verdict> = emptyList(),
)
