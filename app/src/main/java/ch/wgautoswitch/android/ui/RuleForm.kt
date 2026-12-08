package ch.wgautoswitch.android.ui

import ch.wgautoswitch.decide.ConfigError
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Settings
import ch.wgautoswitch.decide.validate

/**
 * The rule editor's fields as the user typed them, and their strict conversion into a
 * [Rule]. Pure Kotlin without Android imports, so it is unit-tested on the JVM.
 *
 * Empty optional fields mean "not checked". [tunnel] null means "trusted – tunnel off".
 * [tlsPin] has no field yet; an existing value is kept unchanged.
 */
data class RuleForm(
    val name: String = "",
    val kind: Kind = Kind.WIFI,
    val tunnel: String? = null,
    val ssid: String = "",
    /** One BSSID or prefix (4–6 octets) per line. */
    val bssids: String = "",
    val security: Security? = null,
    val dnsSuffix: String = "",
    val gatewayIp: String = "",
    val dhcpServer: String = "",
    val tlsPin: String? = null,
) {
    enum class Field { NAME, TUNNEL, SSID, BSSIDS, DNS, GATEWAY, DHCP, TLS_PIN, STRENGTH }

    enum class Error(val field: Field) {
        NAME_INVALID(Field.NAME),
        NAME_TAKEN(Field.NAME),
        TUNNEL_MISSING(Field.TUNNEL),
        SSID_INVALID(Field.SSID),
        BSSID_INVALID(Field.BSSIDS),
        DNS_INVALID(Field.DNS),
        GATEWAY_INVALID(Field.GATEWAY),
        DHCP_INVALID(Field.DHCP),
        TLS_PIN_INVALID(Field.TLS_PIN),
        /** Trusted rule without the required properties. */
        TOO_WEAK(Field.STRENGTH),
        /** Rule without any property. */
        EMPTY(Field.STRENGTH),
    }

    sealed interface Result {
        data class Ok(val rule: Rule) : Result
        data class Invalid(val errors: Set<Error>) : Result
    }

    /**
     * Converts the form into a rule, or says which fields are wrong. [otherNames] are the
     * names of all other rules (not this one), [tunnels] the existing tunnels.
     */
    fun toRule(otherNames: Collection<String>, tunnels: Set<String>): Result {
        val errors = mutableSetOf<Error>()
        val wifi = kind == Kind.WIFI
        val macs = if (wifi) {
            bssids.split('\n', '\r', ',', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val parsed = Mac.parse(line, allowPrefix = true)
                    if (parsed == null) errors += Error.BSSID_INVALID
                    parsed
                }
                .distinct()
        } else {
            emptyList()
        }
        val rule = Rule(
            name = name.trim(),
            kind = kind,
            tunnel = tunnel,
            ssid = if (wifi) ssid.takeIf { it.isNotEmpty() } else null,   // SSID exactly as typed: spaces count
            bssids = macs,
            security = if (wifi) security else null,
            dnsSuffix = dnsSuffix.trim().takeIf { it.isNotEmpty() },
            gatewayIp = gatewayIp.trim().takeIf { it.isNotEmpty() },
            dhcpServer = dhcpServer.trim().takeIf { it.isNotEmpty() },
            tlsPin = tlsPin,
        )
        if (otherNames.any { it.equals(rule.name, ignoreCase = true) }) errors += Error.NAME_TAKEN
        // Same checks as for rules.json; the default tunnel does not matter for one rule
        val settings = Settings(defaultTunnel = null, tunnels = tunnels)
        for (e in validate(listOf(rule), settings)) {
            when (e.code) {
                ConfigError.Code.INVALID_RULE_NAME -> errors += Error.NAME_INVALID
                ConfigError.Code.RULE_TUNNEL_MISSING -> errors += Error.TUNNEL_MISSING
                ConfigError.Code.INVALID_SSID -> errors += Error.SSID_INVALID
                ConfigError.Code.INVALID_DNS_SUFFIX -> errors += Error.DNS_INVALID
                ConfigError.Code.INVALID_GATEWAY_IP -> errors += Error.GATEWAY_INVALID
                ConfigError.Code.INVALID_DHCP_SERVER -> errors += Error.DHCP_INVALID
                ConfigError.Code.INVALID_TLS_PIN -> errors += Error.TLS_PIN_INVALID
                ConfigError.Code.RULE_TOO_WEAK -> errors += Error.TOO_WEAK
                ConfigError.Code.RULE_EMPTY -> errors += Error.EMPTY
                else -> errors += Error.EMPTY            // cannot happen for a single rule built here
            }
        }
        return if (errors.isEmpty()) Result.Ok(rule) else Result.Invalid(errors)
    }

    companion object {
        fun of(r: Rule) = RuleForm(
            name = r.name,
            kind = r.kind,
            tunnel = r.tunnel,
            ssid = r.ssid.orEmpty(),
            bssids = r.bssids.joinToString("\n"),
            security = r.security,
            dnsSuffix = r.dnsSuffix.orEmpty(),
            gatewayIp = r.gatewayIp.orEmpty(),
            dhcpServer = r.dhcpServer.orEmpty(),
            tlsPin = r.tlsPin,
        )
    }
}
