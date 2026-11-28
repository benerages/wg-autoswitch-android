package ch.wgautoswitch.decide

/*
 * Helpers for the "Current network" screen and the network layer.
 * Pure functions, no Android imports.
 */

/** Result of [suggestTrustRule]. */
sealed interface Suggestion {
    data class Ok(val rule: Rule) : Suggestion
    data class NotPossible(val why: Why) : Suggestion

    enum class Why {
        /** Mobile and other networks are never trusted. */
        NEVER_TRUSTED_KIND,
        /** Open, OWE, WEP or unknown security type (on Android 10/11 the type cannot be read). */
        UNPROTECTED_WIFI,
        /** Metered Wi-Fi, typically a phone's hotspot. */
        METERED_WIFI,
        /** SSID or BSSID unreadable – usually the location permission is missing. */
        WIFI_IDENTITY_MISSING,
        /** Ethernet without DNS search domain. */
        DOMAIN_MISSING,
        /** No default gateway. */
        GATEWAY_MISSING,
    }
}

/**
 * Builds a "trusted network" rule (tunnel = none) from the current properties of [f],
 * using exactly the required properties plus the gateway where available, so the rule
 * is as strict as the network allows. The name is unique among [existingNames].
 *
 * The result always passes [ruleStrongEnough]; mesh prefixes or lists are added by
 * editing the rule afterwards.
 */
fun suggestTrustRule(f: Iface, existingNames: Collection<String>): Suggestion {
    val rule = when (f.kind) {
        Kind.MOBILE, Kind.OTHER -> return Suggestion.NotPossible(Suggestion.Why.NEVER_TRUSTED_KIND)
        Kind.WIFI -> {
            if (f.ssid == null || f.bssid == null) return Suggestion.NotPossible(Suggestion.Why.WIFI_IDENTITY_MISSING)
            val sec = f.security
            if (sec == null || !sec.isProtected) return Suggestion.NotPossible(Suggestion.Why.UNPROTECTED_WIFI)
            if (f.metered) return Suggestion.NotPossible(Suggestion.Why.METERED_WIFI)
            Rule(
                name = uniqueName("wifi-" + slug(f.ssid), existingNames),
                kind = Kind.WIFI, tunnel = null,
                ssid = f.ssid, bssids = listOf(f.bssid), security = sec,
                gatewayIp = f.gatewayIp,
            )
        }
        Kind.ETHERNET -> {
            val domain = f.dnsDomains.firstOrNull() ?: return Suggestion.NotPossible(Suggestion.Why.DOMAIN_MISSING)
            val gw = f.gatewayIp ?: return Suggestion.NotPossible(Suggestion.Why.GATEWAY_MISSING)
            Rule(
                name = uniqueName("lan-" + slug(normDns(domain)), existingNames),
                kind = Kind.ETHERNET, tunnel = null,
                dnsSuffix = normDns(domain), gatewayIp = gw,
            )
        }
    }
    return Suggestion.Ok(rule)
}

/** Keeps [A-Za-z0-9_.-], replaces everything else with '-', at most 40 characters. */
private fun slug(s: String): String {
    val out = s.map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_.-") it else '-' }
        .joinToString("").trim('-').take(40)
    return out.ifEmpty { "net" }
}

private fun uniqueName(base: String, existing: Collection<String>): String {
    val taken = existing.map { it.lowercase() }.toSet()
    if (base.lowercase() !in taken) return base
    var i = 2
    while ("$base-$i".lowercase() in taken) i++
    return "$base-$i"
}

/**
 * A5: mobile data that runs next to a validated non-mobile network is a pure backup and
 * carries no traffic. The network layer applies this after reading all networks.
 */
fun markMobileBackup(ifaces: List<Iface>): List<Iface> {
    val primary = ifaces.any { it.kind != Kind.MOBILE && it.carriesTraffic && it.validated }
    if (!primary) return ifaces
    return ifaces.map { if (it.kind == Kind.MOBILE) it.copy(carriesTraffic = false) else it }
}
