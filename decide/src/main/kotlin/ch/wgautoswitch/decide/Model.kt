package ch.wgautoswitch.decide

/*
 * Datenmodell der Entscheidungslogik (portiert aus decide.h der Windows-Version).
 *
 * Unterschiede zu Windows, begründet in der Projektanweisung:
 *  - drei Zustände OFF / BLOCK / ON statt «Tunnel-Index oder keiner»
 *  - Gateway-MAC ist auf Android 10+ nicht lesbar; dafür BSSID, Sicherheitstyp,
 *    Gateway-IP, DHCP-Server und optional eine TLS-Prüfung mit gepinntem Zertifikat
 *  - DNS-Suchdomänen sind eine Liste (LinkProperties.getDomains())
 *  - Tunnel werden per Name statt per Index referenziert
 *
 * Keine Android-Importe: Das Modul ist reines Kotlin und auf der JVM testbar.
 */

/** Soll-Zustand des Dienstes. */
enum class Target { OFF, BLOCK, ON }

/** Art der Netzschnittstelle (entspricht IfKind). */
enum class Kind { WIFI, ETHERNET, MOBILE, OTHER }

/**
 * WLAN-Sicherheitstyp (aus WifiInfo.getCurrentSecurityType(), API 31+).
 * OPEN, OWE («Enhanced Open», verschlüsselt, aber ohne Authentisierung) und WEP
 * gelten nicht als geschützt: Jeder kann ein solches Netz mit gleicher SSID aufspannen.
 */
enum class Security(val isProtected: Boolean) {
    OPEN(false), OWE(false), WEP(false),
    WPA2(true), WPA3(true), ENTERPRISE(true),
    UNKNOWN(false),
}

/** Sparsam: OFF im vertrauten Netz. Strikt (System-Sperre aktiv): nie OFF. */
enum class Mode { SPARSAM, STRIKT }

/**
 * MAC-Adresse (6 Oktette) oder BSSID-Präfix (4–5 Oktette, für Mesh-Systeme,
 * deren Access Points sich nur in den letzten Stellen unterscheiden).
 */
class Mac private constructor(private val octets: IntArray) {
    val isPrefix: Boolean get() = octets.size < 6
    val size: Int get() = octets.size

    /** true, wenn [full] (6 Oktette) mit dieser Adresse bzw. diesem Präfix beginnt. */
    fun matches(full: Mac): Boolean {
        if (full.octets.size != 6) return false
        for (i in octets.indices) if (octets[i] != full.octets[i]) return false
        return true
    }

    override fun equals(other: Any?): Boolean = other is Mac && octets.contentEquals(other.octets)
    override fun hashCode(): Int = octets.contentHashCode()
    override fun toString(): String = octets.joinToString(":") { it.toString(16).padStart(2, '0') }

    companion object {
        /**
         * "00:11:22:aa:bb:cc" oder "00-11-22-AA-BB-CC" (wie ParseMac).
         * Mit [allowPrefix] auch 4 oder 5 Oktette. Ungültig → null.
         */
        fun parse(s: String, allowPrefix: Boolean = false): Mac? {
            val parts = s.split(':', '-')
            val okCount = if (allowPrefix) parts.size in 4..6 else parts.size == 6
            if (!okCount) return null
            val out = IntArray(parts.size)
            for ((i, p) in parts.withIndex()) {
                if (p.length != 2) return null
                val hi = hexVal(p[0]); val lo = hexVal(p[1])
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
 * Merkmale einer aktiven Netzschnittstelle (entspricht IfInfo).
 * Die Netzschicht (Modul net) füllt sie aus NetworkCapabilities und LinkProperties.
 * Eigene VPN-Netze (TRANSPORT_VPN) werden dort bereits herausgefiltert (A7).
 *
 * @param handle         Network.getNetworkHandle(), nur für den Netzschlüssel
 * @param carriesTraffic Netz hat INTERNET, ist nicht suspendiert und trägt Verkehr
 *                       (Mobilfunk als reines Backup neben WLAN: false, A5)
 * @param validated      NET_CAPABILITY_VALIDATED
 * @param captive        NET_CAPABILITY_CAPTIVE_PORTAL
 * @param metered        WLAN als getaktet gemeldet (typisch: Hotspot eines Handys)
 * @param ssid           ohne Anführungszeichen; null, wenn unbekannt oder geschwärzt
 * @param bssid          null, wenn unbekannt oder geschwärzt (02:00:00:00:00:00 → null)
 * @param tlsPinsOk      Kennungen der gepinnten Zertifikate, deren Prüfung auf diesem
 *                       Netz gelungen ist (leer, wenn keine Prüfung gelaufen ist)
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
 * Regel (entspricht Rule bzw. [network.<name>] in config.ini).
 * Alle angegebenen Merkmale müssen passen; die erste passende Regel gewinnt.
 *
 * @param tunnel  Name des Tunnels, den das Netz bekommt; null = vertraut, kein Tunnel ("none")
 * @param bssids  eine oder mehrere BSSIDs bzw. BSSID-Präfixe (Mesh); eine davon muss passen
 * @param tlsPin  Kennung eines gepinnten Zertifikats (Prüfung läuft im Dienst)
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
 * Allgemeine Einstellungen (entspricht Config bzw. "general").
 *
 * @param tunnels      Namen aller vorhandenen, gültigen Tunnel
 * @param noNetworkOn  no_network = on: Tunnel auch ohne Netz anlassen
 * @param mode         wird automatisch STRIKT, wenn isLockdownEnabled() wahr ist
 */
data class Settings(
    val defaultTunnel: String?,
    val tunnels: Set<String>,
    val noNetworkOn: Boolean = false,
    val mode: Mode = Mode.SPARSAM,
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) {
    companion object {
        const val DEFAULT_DEBOUNCE_MS = 2500L
    }
}

/** Grund eines Entscheids – für Anzeige, Benachrichtigung und Protokoll. */
enum class Reason {
    /** Alle relevanten Netze vertraut (sparsam). */
    TRUSTED,
    /** Mindestens ein Netz unvertraut oder unbekannt. */
    UNTRUSTED,
    /** Kein Netz. */
    NO_NETWORK,
    /** Netzwerk- oder Konfigurationszustand unklar (F4). */
    STATE_UNKNOWN,
    /** Netze verlangen verschiedene Tunnel → Standardtunnel (F5). */
    CONFLICT,
    /** Schutz nötig, aber kein (gültiger) Tunnel vorhanden. */
    NO_TUNNEL,
    /** Captive Portal: kein Tunnel möglich, bis VALIDATED kommt. */
    CAPTIVE,
    /** Captive Portal: Anmeldung vom Benutzer für kurze Zeit erlaubt. */
    CAPTIVE_LOGIN,
    /** Modus strikt: vertrautes Netz bekommt trotzdem den Tunnel. */
    STRICT_TRUSTED,
}

/** Einstufung eines einzelnen Netzes, auch für den Bildschirm «Aktuelles Netz». */
data class Verdict(
    val iface: Iface,
    /** Name der passenden Regel oder null. */
    val rule: String?,
    /** true = vertraut (Regel mit tunnel = none passt und das Netz darf vertraut sein). */
    val trusted: Boolean,
    /** gewünschter Tunnel, wenn nicht vertraut (Regel-Tunnel oder Standardtunnel). */
    val wantTunnel: String?,
)

/**
 * Ergebnis (entspricht Decision).
 * @param tunnel      bei ON der zu startende Tunnel, sonst null
 * @param captiveHold Tunnel wegen Captive Portal zurückgehalten
 * @param failSafe    Zustand nicht bestimmbar
 */
data class Decision(
    val target: Target,
    val tunnel: String?,
    val reason: Reason,
    val captiveHold: Boolean = false,
    val failSafe: Boolean = false,
    val verdicts: List<Verdict> = emptyList(),
)
