package ch.wgautoswitch.decide

/*
 * Core decision (F2–F5, captive portal), ported from decide.h.
 * All functions are pure and deterministic: same input, same output.
 */

// ------------------------------------------------------------ rules

/**
 * Safety rule (replaces RuleStrongEnough).
 *
 * A rule that switches the tunnel ON is harmless and may have a single property
 * (as on Windows). A rule that switches it OFF (tunnel = null) needs at least two
 * properties, one of which is not a mere name:
 *  - Wi-Fi:    SSID + BSSID (or prefix/list) + protected security type
 *  - Ethernet: DNS search domain + gateway IP
 *  - both:     pinned TLS certificate + at least one more property
 *  - mobile and other networks: never trusted
 * On Windows the gateway MAC played this role; it cannot be read on Android.
 */
fun ruleStrongEnough(r: Rule): Boolean {
    val validPin = r.tlsPin != null && TlsPin.parse(r.tlsPin) != null
    val features = listOf(
        r.ssid != null, r.bssids.isNotEmpty(), r.security != null,
        r.dnsSuffix != null, r.gatewayIp != null, r.dhcpServer != null, validPin,
    ).count { it }
    if (features == 0) return false
    if (r.tunnel != null) return true

    val tlsStrong = validPin && features >= 2
    return when (r.kind) {
        Kind.WIFI -> tlsStrong ||
            (r.ssid != null && r.bssids.isNotEmpty() && r.security?.isProtected == true)
        Kind.ETHERNET -> tlsStrong || (r.dnsSuffix != null && r.gatewayIp != null)
        Kind.MOBILE, Kind.OTHER -> false
    }
}

/**
 * Every property given in the rule must match (like RuleMatches).
 * If the network lacks a property (e.g. SSID redacted because the location permission
 * is missing), the rule does not match – the network then counts as unknown (fail-safe).
 */
fun ruleMatches(r: Rule, f: Iface): Boolean {
    if (r.kind != f.kind) return false
    if (r.ssid != null && r.ssid != f.ssid) return false               // SSID: exact, like StrEq
    if (r.bssids.isNotEmpty()) {
        val b = f.bssid ?: return false
        if (r.bssids.none { it.matches(b) }) return false
    }
    if (r.security != null && r.security != f.security) return false
    if (r.dnsSuffix != null && f.dnsDomains.none { dnsEq(it, r.dnsSuffix) }) return false
    if (r.gatewayIp != null && !ipEq(r.gatewayIp, f.gatewayIp)) return false
    if (r.dhcpServer != null && !ipEq(r.dhcpServer, f.dhcpServer)) return false
    if (r.tlsPin != null && r.tlsPin !in f.tlsPinsOk) return false
    return true
}

/** First matching rule (like MatchRule). Rules that are too weak are skipped. */
fun matchRule(rules: List<Rule>, f: Iface): Rule? =
    rules.firstOrNull { ruleStrongEnough(it) && ruleMatches(it, f) }

/**
 * May this network be trusted at all? Second line of defence, independent of the
 * rules: never for mobile, other networks, open/OWE/WEP Wi-Fi and metered Wi-Fi (hotspot).
 */
fun canBeTrusted(f: Iface): Boolean = when (f.kind) {
    Kind.ETHERNET -> true
    Kind.WIFI -> f.security?.isProtected == true && !f.metered
    Kind.MOBILE, Kind.OTHER -> false
}

/** Classifies one network – basis for decide() and the "Current network" screen. */
fun classify(f: Iface, rules: List<Rule>, s: Settings): Verdict {
    val r = matchRule(rules, f)
    val trusted = r != null && r.tunnel == null && canBeTrusted(f)
    val want = when {
        trusted -> null
        r != null && r.tunnel != null -> r.tunnel
        else -> s.defaultTunnel        // unknown or rule does not apply → default tunnel
    }
    return Verdict(f, r?.name, trusted, want)
}

// ------------------------------------------------------------ decision

/**
 * Core decision.
 *
 * @param stateKnown false if the network state or the configuration is unclear
 *                   (e.g. validate() reports errors) → fail-safe (F4)
 * @param portalLoginAllowed the user chose "Allow portal sign-in (5 min)"
 *
 * Rules:
 *  - no network → OFF (F3), with no_network = on → ON; never OFF in strict mode
 *  - several networks (F5): OFF only if ALL are trusted; different tunnels → default tunnel
 *  - protection needed but no valid tunnel → BLOCK (never OFF)
 *  - captive portal → BLOCK until VALIDATED (Windows: tunnel off; here that would be a leak)
 */
fun decide(
    ifaces: List<Iface>,
    rules: List<Rule>,
    s: Settings,
    stateKnown: Boolean = true,
    portalLoginAllowed: Boolean = false,
): Decision {
    if (!stateKnown) return protect(s, s.defaultTunnel, Reason.STATE_UNKNOWN, failSafe = true)

    // A5: only networks that carry traffic. If none does (e.g. Wi-Fi without internet as
    // the only network), all are assessed – better too much protection than too little.
    val relevant = ifaces.filter { it.carriesTraffic }.ifEmpty { ifaces }

    if (relevant.isEmpty()) {
        return when {
            s.noNetworkOn -> protect(s, s.defaultTunnel, Reason.NO_NETWORK)
            s.mode == Mode.STRICT -> Decision(Target.BLOCK, null, Reason.NO_NETWORK)
            else -> Decision(Target.OFF, null, Reason.NO_NETWORK)
        }
    }

    val verdicts = relevant.map { classify(it, rules, s) }
    val wanted = verdicts.filter { !it.trusted }

    if (wanted.isEmpty()) {
        return if (s.mode == Mode.STRICT) {
            protect(s, s.defaultTunnel, Reason.STRICT_TRUSTED, verdicts = verdicts)
        } else {
            Decision(Target.OFF, null, Reason.TRUSTED, verdicts = verdicts)
        }
    }

    val names = wanted.map { it.wantTunnel }.distinct()
    val conflict = names.size > 1
    val tunnel = if (conflict) s.defaultTunnel else names.single()
    val reason = if (conflict) Reason.CONFLICT else Reason.UNTRUSTED
    val d = protect(s, tunnel, reason, verdicts = verdicts)

    // Captive portal (hotel, train): sign-in is only possible without tunnel and without block.
    if (d.target == Target.ON && relevant.any { it.captive && !it.validated }) {
        return if (portalLoginAllowed && s.mode == Mode.FRUGAL) {
            Decision(Target.OFF, null, Reason.CAPTIVE_LOGIN, captiveHold = true, verdicts = verdicts)
        } else {
            Decision(Target.BLOCK, null, Reason.CAPTIVE, captiveHold = true, verdicts = verdicts)
        }
    }
    return d
}

/** ON with [tunnel] if it exists; otherwise BLOCK. Protection never falls back to OFF. */
private fun protect(
    s: Settings,
    tunnel: String?,
    reason: Reason,
    failSafe: Boolean = false,
    verdicts: List<Verdict> = emptyList(),
): Decision =
    if (tunnel != null && tunnel in s.tunnels) {
        Decision(Target.ON, tunnel, reason, failSafe = failSafe, verdicts = verdicts)
    } else {
        Decision(Target.BLOCK, null, if (failSafe) reason else Reason.NO_TUNNEL, failSafe = failSafe, verdicts = verdicts)
    }

// ------------------------------------------------------------ network key

/**
 * Fingerprint of the relevant networks (FNV-1a, 64 bit, like NetFingerprint).
 * Manual switching holds until this value changes; a change from OFF triggers BLOCK.
 *
 * The BSSID deliberately does NOT go in: roaming between access points is not a
 * network change (A7). VALIDATED/CAPTIVE do not go in either, otherwise every flap of
 * the validation would count as a new network. Callback order does not matter
 * (sorted by handle).
 */
fun netFingerprint(ifaces: List<Iface>): Long {
    var h = -0x340d631b7bdddcdbL          // 14695981039346656037 as Long (FNV offset basis)
    fun mix(v: Int) {
        h = (h xor v.toLong()) * 0x100000001b3L
    }

    fun mixStr(s: String?) {
        s?.forEach { mix(it.code) }
        mix(0xFF)
    }

    val relevant = ifaces.filter { it.carriesTraffic }.ifEmpty { ifaces }
    for (f in relevant.sortedBy { it.handle }) {
        mix(f.kind.ordinal + 1)
        mix((f.handle ushr 32).toInt())
        mix(f.handle.toInt())
        mixStr(f.ssid)
        mix(f.security?.ordinal ?: -1)
        mixStr(f.gatewayIp?.let(::normIp))
        f.dnsDomains.map { normDns(it) }.sorted().forEach { mixStr(it) }
        mix(0xFE)
    }
    return h
}

// ------------------------------------------------------------ transitions

/**
 * What the service should do right now and what only after debouncing.
 * @param now   apply immediately (null = nothing)
 * @param later re-assess and apply after [Settings.debounceMs] of quiet (null = nothing)
 */
data class Plan(val now: Target?, val later: Target?)

/**
 * Asymmetric rule (binding): more protection applies at once, less protection only
 * after debouncing and a positive classification (A6, A9).
 *  - new or changed network from OFF → BLOCK at once, then decide
 *  - new or changed network from ON → ON stays (already protected, no leak possible;
 *    WireGuard roams by itself), then decide. Decided 2026-11-28: avoids needlessly
 *    tearing down the running tunnel on every network change.
 *  - decision BLOCK → at once
 *  - from OFF to ON (same network) → BLOCK at once, ON after debouncing
 *  - anything that lowers protection (BLOCK→ON, BLOCK→OFF, ON→OFF) → after debouncing
 */
fun plan(current: Target, decided: Target, networkChanged: Boolean): Plan {
    val blockNow = if (current != Target.BLOCK) Target.BLOCK else null
    return when {
        decided == Target.BLOCK -> Plan(blockNow, null)
        networkChanged && current == Target.ON -> Plan(null, decided)
        networkChanged -> Plan(blockNow, decided)
        decided == current -> Plan(null, null)
        current == Target.OFF -> Plan(Target.BLOCK, decided)   // OFF → ON
        else -> Plan(null, decided)                             // BLOCK → ON/OFF, ON → OFF
    }
}

/** Backoff after a failed tunnel start: 30 s, 2 min, then 10 min. BLOCK stays. */
fun backoffMs(attempt: Int): Long = when {
    attempt <= 0 -> 30_000L
    attempt == 1 -> 120_000L
    else -> 600_000L
}

// ------------------------------------------------------------ comparisons

/** DNS names case-insensitive and without a trailing dot (like StrIEq). */
internal fun normDns(s: String): String = s.trimEnd('.').lowercase()

internal fun dnsEq(a: String, b: String): Boolean = normDns(a) == normDns(b)

/** Canonical form for IP comparison/fingerprinting: 8 hextets for IPv6, lowercase otherwise. */
private fun normIp(ip: String): String =
    parseIpv6(ip)?.joinToString(":") { it.toString(16) } ?: ip.lowercase()

/** IP addresses compared canonically (compressed and expanded IPv6 match); missing never matches. */
internal fun ipEq(rule: String, actual: String?): Boolean {
    if (actual == null) return false
    val a = parseIpv6(rule)
    val b = parseIpv6(actual)
    if (a != null && b != null) return a.contentEquals(b)
    return rule.lowercase() == actual.lowercase()
}
