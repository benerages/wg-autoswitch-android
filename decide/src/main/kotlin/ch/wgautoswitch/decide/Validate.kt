package ch.wgautoswitch.decide

/*
 * Validation of names and configuration (ported from the Is… helpers of decide.h).
 * Input from file, QR code and editor is checked strictly here before it reaches
 * decide(). Invalid configuration → decide(stateKnown = false).
 *
 * Not ported: ParseVersion/CompareVersion (the Android app has no auto-update).
 */

const val MAX_TUNNELS = 16
const val MAX_RULES = 32

/**
 * Tunnel name as in WireGuard for Android: [A-Za-z0-9_=+.-], 1..15 characters
 * (limit of Android interface names; Windows allowed 32). "none" is reserved.
 */
fun isValidTunnelName(s: String): Boolean =
    s.length in 1..15 && s.all { it.isAsciiAlnum() || it in "_=+.-" } && !s.equals("none", ignoreCase = true)

/** Rule name: [A-Za-z0-9_.-], 1..47 characters (like IsValidRuleName). */
fun isValidRuleName(s: String): Boolean =
    s.length in 1..47 && s.all { it.isAsciiAlnum() || it in "_.-" }

/** DNS search domain: [A-Za-z0-9.-], 1..255 characters (like IsValidDnsSuffix). */
fun isValidDnsSuffix(s: String): Boolean =
    s.length in 1..255 && s.all { it.isAsciiAlnum() || it in ".-" }

/** SSID: 1..32 bytes in UTF-8 (IEEE 802.11), no control characters. */
fun isValidSsid(s: String): Boolean =
    s.isNotEmpty() && s.toByteArray(Charsets.UTF_8).size <= 32 && s.none { it.isISOControl() }

/**
 * IP address as a literal (IPv4 dotted quad or IPv6). Deliberately without InetAddress:
 * that could trigger a DNS lookup for non-literals.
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
 * A configuration error. Language-neutral: the app turns [code] into a localised text
 * (English/German); [subject] is the rule or tunnel name concerned, [detail] e.g. the
 * referenced tunnel.
 */
data class ConfigError(val code: Code, val subject: String? = null, val detail: String? = null) {
    enum class Code {
        TOO_MANY_TUNNELS,
        INVALID_TUNNEL_NAME,
        DEFAULT_TUNNEL_MISSING,
        DEBOUNCE_OUT_OF_RANGE,
        TOO_MANY_RULES,
        DUPLICATE_RULE_NAME,
        INVALID_RULE_NAME,
        RULE_TUNNEL_MISSING,
        INVALID_SSID,
        INVALID_DNS_SUFFIX,
        INVALID_GATEWAY_IP,
        INVALID_DHCP_SERVER,
        WIFI_PROPERTIES_ON_NON_WIFI_RULE,
        /** A rule with tunnel = none lacks the required properties. */
        RULE_TOO_WEAK,
        /** A rule without any property. */
        RULE_EMPTY,
    }
}

/** Checks rules and settings. Empty list = valid. */
fun validate(rules: List<Rule>, s: Settings): List<ConfigError> {
    val errors = mutableListOf<ConfigError>()
    fun err(code: ConfigError.Code, subject: String? = null, detail: String? = null) {
        errors += ConfigError(code, subject, detail)
    }

    if (s.tunnels.size > MAX_TUNNELS) err(ConfigError.Code.TOO_MANY_TUNNELS)
    s.tunnels.filterNot { isValidTunnelName(it) }.forEach { err(ConfigError.Code.INVALID_TUNNEL_NAME, it) }
    if (s.defaultTunnel != null && s.defaultTunnel !in s.tunnels) {
        err(ConfigError.Code.DEFAULT_TUNNEL_MISSING, s.defaultTunnel)
    }
    if (s.debounceMs !in 500L..30_000L) err(ConfigError.Code.DEBOUNCE_OUT_OF_RANGE)

    if (rules.size > MAX_RULES) err(ConfigError.Code.TOO_MANY_RULES)
    rules.groupBy { it.name.lowercase() }.filter { it.value.size > 1 }
        .forEach { err(ConfigError.Code.DUPLICATE_RULE_NAME, it.value.first().name) }

    for (r in rules) {
        val n = r.name
        if (!isValidRuleName(n)) err(ConfigError.Code.INVALID_RULE_NAME, n)
        if (r.tunnel != null && r.tunnel !in s.tunnels) err(ConfigError.Code.RULE_TUNNEL_MISSING, n, r.tunnel)
        if (r.ssid != null && !isValidSsid(r.ssid)) err(ConfigError.Code.INVALID_SSID, n)
        if (r.dnsSuffix != null && !isValidDnsSuffix(r.dnsSuffix)) err(ConfigError.Code.INVALID_DNS_SUFFIX, n)
        if (r.gatewayIp != null && !isValidIp(r.gatewayIp)) err(ConfigError.Code.INVALID_GATEWAY_IP, n)
        if (r.dhcpServer != null && !isValidIp(r.dhcpServer)) err(ConfigError.Code.INVALID_DHCP_SERVER, n)
        if (r.kind != Kind.WIFI && (r.ssid != null || r.bssids.isNotEmpty() || r.security != null)) {
            err(ConfigError.Code.WIFI_PROPERTIES_ON_NON_WIFI_RULE, n)
        }
        if (!ruleStrongEnough(r)) {
            err(if (r.tunnel == null) ConfigError.Code.RULE_TOO_WEAK else ConfigError.Code.RULE_EMPTY, n)
        }
    }
    return errors
}
