package ch.wgautoswitch.decide

/*
 * Prüfung von Namen und Konfiguration (portiert aus den Is…-Helfern von decide.h).
 * Eingaben aus Datei, QR-Code und Editor werden hier strikt geprüft, bevor sie
 * in decide() gelangen. Ungültige Konfiguration → decide(stateKnown = false).
 *
 * Nicht portiert: ParseVersion/CompareVersion (die Android-App hat kein Auto-Update).
 */

const val MAX_TUNNELS = 16
const val MAX_RULES = 32

/**
 * Tunnelname wie in WireGuard für Android: [A-Za-z0-9_=+.-], 1..15 Zeichen
 * (Grenze der Android-Schnittstellennamen; Windows erlaubte 32). "none" ist reserviert.
 */
fun isValidTunnelName(s: String): Boolean =
    s.length in 1..15 && s.all { it.isAsciiAlnum() || it in "_=+.-" } && !s.equals("none", ignoreCase = true)

/** Regelname: [A-Za-z0-9_.-], 1..47 Zeichen (wie IsValidRuleName). */
fun isValidRuleName(s: String): Boolean =
    s.length in 1..47 && s.all { it.isAsciiAlnum() || it in "_.-" }

/** DNS-Suchdomäne: [A-Za-z0-9.-], 1..255 Zeichen (wie IsValidDnsSuffix). */
fun isValidDnsSuffix(s: String): Boolean =
    s.length in 1..255 && s.all { it.isAsciiAlnum() || it in ".-" }

/** SSID: 1..32 Byte in UTF-8 (IEEE 802.11), ohne Steuerzeichen. */
fun isValidSsid(s: String): Boolean =
    s.isNotEmpty() && s.toByteArray(Charsets.UTF_8).size <= 32 && s.none { it.isISOControl() }

/**
 * IP-Adresse als Literal (IPv4 dotted-quad oder IPv6). Bewusst ohne InetAddress:
 * Das könnte bei Nicht-Literalen eine DNS-Abfrage auslösen.
 */
fun isValidIp(s: String): Boolean = isIpv4(s) || isIpv6(s)

private fun isIpv4(s: String): Boolean {
    val parts = s.split('.')
    return parts.size == 4 && parts.all { p ->
        p.length in 1..3 && p.all { it in '0'..'9' } && p.toInt() <= 255 && (p.length == 1 || p[0] != '0')
    }
}

private fun isIpv6(s: String): Boolean {
    if (s.length !in 2..39 || s.count { it == ':' } < 2) return false
    if (!s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' }) return false
    val doubles = s.windowed(2).count { it == "::" }
    if (doubles > 1 || s.contains(":::")) return false
    val groups = s.split(':')
    if (groups.any { it.length > 4 }) return false
    val nonEmpty = groups.count { it.isNotEmpty() }
    return if (doubles == 1) nonEmpty < 8 else groups.size == 8 && nonEmpty == 8
}

private fun Char.isAsciiAlnum(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

/**
 * Prüft Regeln und Einstellungen. Leere Liste = gültig.
 * Meldungen sind für die Anzeige gedacht (deutsch).
 */
fun validate(rules: List<Rule>, s: Settings): List<String> {
    val errors = mutableListOf<String>()

    if (s.tunnels.size > MAX_TUNNELS) errors += "Mehr als $MAX_TUNNELS Tunnel"
    s.tunnels.filterNot { isValidTunnelName(it) }.forEach { errors += "Ungültiger Tunnelname «$it»" }
    if (s.defaultTunnel != null && s.defaultTunnel !in s.tunnels) {
        errors += "Standardtunnel «${s.defaultTunnel}» existiert nicht"
    }
    if (s.debounceMs !in 500L..30_000L) errors += "Entprellung ausserhalb 0,5–30 s"

    if (rules.size > MAX_RULES) errors += "Mehr als $MAX_RULES Regeln"
    rules.groupBy { it.name.lowercase() }.filter { it.value.size > 1 }
        .forEach { errors += "Regelname «${it.value.first().name}» mehrfach" }

    for (r in rules) {
        val n = r.name
        if (!isValidRuleName(n)) errors += "Ungültiger Regelname «$n»"
        if (r.tunnel != null && r.tunnel !in s.tunnels) errors += "Regel «$n»: Tunnel «${r.tunnel}» existiert nicht"
        if (r.ssid != null && !isValidSsid(r.ssid)) errors += "Regel «$n»: ungültige SSID"
        if (r.dnsSuffix != null && !isValidDnsSuffix(r.dnsSuffix)) errors += "Regel «$n»: ungültige DNS-Suchdomäne"
        if (r.gatewayIp != null && !isValidIp(r.gatewayIp)) errors += "Regel «$n»: ungültige Gateway-IP"
        if (r.dhcpServer != null && !isValidIp(r.dhcpServer)) errors += "Regel «$n»: ungültiger DHCP-Server"
        if (r.kind != Kind.WIFI && (r.ssid != null || r.bssids.isNotEmpty() || r.security != null)) {
            errors += "Regel «$n»: WLAN-Merkmale bei Nicht-WLAN-Regel"
        }
        if (!ruleStrongEnough(r)) {
            errors += if (r.tunnel == null) {
                "Regel «$n»: zu schwach, um den Tunnel auszuschalten (siehe Pflichtmerkmale)"
            } else {
                "Regel «$n»: ohne Merkmal"
            }
        }
    }
    return errors
}
