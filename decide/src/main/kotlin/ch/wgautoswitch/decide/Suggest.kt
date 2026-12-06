package ch.wgautoswitch.decide

/*
 * Helpers for the "Current network" screen and the network layer.
 * Pure functions, no Android imports.
 */

/** Result of [suggestTrustRule]. */
sealed interface Suggestion {
    data class Ok(val rule: Rule) : Suggestion
    /**
     * A trust rule for the same network already exists; only this access point (or band)
     * is new. [rule] is that rule with the BSSID added, under the same name.
     */
    data class AddAccessPoint(val rule: Rule) : Suggestion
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

/**
 * Like [suggestTrustRule], but first looks for a trust rule that matches this Wi-Fi in
 * everything except the BSSID (same SSID, security type, gateway …). Then the access point
 * is added to that rule instead of creating a second rule for the same network: an access
 * point radiates one BSSID per band (2.4 / 5 / 6 GHz), and a network may have several APs.
 *
 * A BSSID that differs from one already in the rule only in the last octet is another band
 * of the same access point: both are stored as that access point's 5-octet prefix, so a
 * band added later (e.g. 6 GHz) matches without asking again.
 */
fun suggestForNetwork(f: Iface, rules: List<Rule>): Suggestion {
    val fresh = suggestTrustRule(f, rules.map { it.name })
    if (fresh !is Suggestion.Ok || f.kind != Kind.WIFI) return fresh
    val bssid = f.bssid ?: return fresh
    val existing = rules.firstOrNull {
        it.kind == Kind.WIFI && it.tunnel == null && it.bssids.isNotEmpty() &&
            it.bssids.none { m -> m.matches(bssid) } &&
            ruleStrongEnough(it) && ruleMatches(it.copy(bssids = emptyList()), f)
    } ?: return fresh
    return Suggestion.AddAccessPoint(existing.copy(bssids = addBssid(existing.bssids, bssid)))
}

/** Adds [b] to [list]; a second band of the same access point turns both into a 5-octet prefix. */
fun addBssid(list: List<Mac>, b: Mac): List<Mac> {
    if (list.any { it.matches(b) }) return list
    val ap = b.prefix(5)
    val sibling = list.firstOrNull { !it.isPrefix && ap.matches(it) } ?: return list + b
    return list.map { if (it == sibling) ap else it }
}

/**
 * Merges [additional] into [base] (preserving existing prefixes and collapsing sibling
 * bands of the same access point into 5-octet prefixes).
 */
fun mergeBssids(base: List<Mac>, additional: Collection<Mac>): List<Mac> {
    var out = base
    for (mac in additional) {
        out = if (mac.isPrefix) {
            if (out.any { it == mac }) out else out.filterNot { !it.isPrefix && mac.matches(it) } + mac
        } else {
            addBssid(out, mac)
        }
    }
    return out
}

/** Wi-Fi frequency band derived from channel frequency in MHz. */
enum class WifiBand { GHZ_2_4, GHZ_5, GHZ_6 }

fun wifiBandOf(frequencyMhz: Int): WifiBand? = when (frequencyMhz) {
    in 2400..2500 -> WifiBand.GHZ_2_4
    in 4900..5900 -> WifiBand.GHZ_5
    in 5925..7125 -> WifiBand.GHZ_6
    else -> null
}

/** One access point radio seen in a foreground Wi-Fi scan. */
data class VisibleAp(
    val bssid: Mac,
    val ssid: String,
    /** Supported security types from capabilities (e.g. WPA2 + WPA3 in transition mode). */
    val securities: Set<Security>,
    val frequencyMhz: Int = 0,
    val levelDbm: Int = -100,
)

/**
 * Parses Android's ScanResult.capabilities string (e.g. "[WPA2-PSK+SAE-CCMP][RSN-PSK+SAE-CCMP][ESS]")
 * into the set of supported [Security] types. Unknown/unprotected types never pass [Security.isProtected].
 */
fun parseScanCapabilities(capabilities: String): Set<Security> {
    val upper = capabilities.uppercase()
    val out = linkedSetOf<Security>()
    if ("EAP" in upper) out += Security.ENTERPRISE
    if ("SAE" in upper) out += Security.WPA3
    if ("PSK" in upper) out += Security.WPA2
    if ("WEP" in upper) out += Security.WEP
    if ("OWE" in upper) out += Security.OWE
    if (out.isEmpty()) out += Security.OPEN
    return out
}

/**
 * One selectable entry in the AP picker: either a single radio (6-octet MAC) or a collapsed
 * multi-band access point (5-octet prefix) when several bands of the same AP were seen.
 */
data class ApGroup(
    val mac: Mac,
    val bands: Set<WifiBand>,
    val radioCount: Int,
    val bestLevelDbm: Int,
)

/**
 * Filters scanned APs matching [ssid] and [security] (always protected) and groups sibling
 * bands of the same access point (identical first 5 octets) into one [ApGroup].
 */
fun groupMatchingAps(
    ssid: String,
    security: Security?,
    scanned: Collection<VisibleAp>,
    alreadyCovered: List<Mac> = emptyList(),
): List<ApGroup> {
    val filtered = scanned.filter { ap ->
        ap.ssid == ssid &&
            ap.securities.any { it.isProtected } &&
            (security == null || security in ap.securities) &&
            alreadyCovered.none { it.matches(ap.bssid) }
    }
    if (filtered.isEmpty()) return emptyList()
    // Group by 5-octet AP prefix so multi-band APs appear once with all their bands
    val byPrefix = filtered.groupBy { it.bssid.prefix(5) }
    return byPrefix.map { (prefix, radios) ->
        val distinctMacs = radios.map { it.bssid }.distinct()
        val mac = if (distinctMacs.size > 1) prefix else distinctMacs.single()
        val bands = radios.mapNotNull { wifiBandOf(it.frequencyMhz) }.toSortedSet()
        ApGroup(
            mac = mac,
            bands = bands,
            radioCount = distinctMacs.size,
            bestLevelDbm = radios.maxOf { it.levelDbm },
        )
    }.sortedByDescending { it.bestLevelDbm }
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
