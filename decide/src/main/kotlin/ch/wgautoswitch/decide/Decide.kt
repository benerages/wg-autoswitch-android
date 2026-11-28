package ch.wgautoswitch.decide

/*
 * Kernentscheid (F2–F5, Captive Portal), portiert aus decide.h.
 * Alle Funktionen sind rein und deterministisch: gleiche Eingabe, gleiche Ausgabe.
 */

// ------------------------------------------------------------ Regeln

/**
 * Sicherheitsregel (ersetzt RuleStrongEnough).
 *
 * Eine Regel, die den Tunnel EINSCHALTET, ist unkritisch und darf ein einzelnes Merkmal
 * haben (wie unter Windows). Eine Regel, die ihn AUSSCHALTET (tunnel = null), braucht
 * mindestens zwei Merkmale, davon eines, das kein reiner Name ist:
 *  - WLAN:     SSID + BSSID (oder Präfix/Liste) + geschützter Sicherheitstyp
 *  - Ethernet: DNS-Suchdomäne + Gateway-IP
 *  - beide:    gepinntes TLS-Zertifikat + mindestens ein weiteres Merkmal
 *  - Mobilfunk und sonstige Netze: nie vertraut
 * Unter Windows trug die Gateway-MAC diese Rolle; sie ist auf Android nicht lesbar.
 */
fun ruleStrongEnough(r: Rule): Boolean {
    val features = listOf(
        r.ssid != null, r.bssids.isNotEmpty(), r.security != null,
        r.dnsSuffix != null, r.gatewayIp != null, r.dhcpServer != null, r.tlsPin != null,
    ).count { it }
    if (features == 0) return false
    if (r.tunnel != null) return true

    val tlsStrong = r.tlsPin != null && features >= 2
    return when (r.kind) {
        Kind.WIFI -> tlsStrong ||
            (r.ssid != null && r.bssids.isNotEmpty() && r.security?.isProtected == true)
        Kind.ETHERNET -> tlsStrong || (r.dnsSuffix != null && r.gatewayIp != null)
        Kind.MOBILE, Kind.OTHER -> false
    }
}

/**
 * Alle in der Regel angegebenen Merkmale müssen passen (wie RuleMatches).
 * Fehlt ein Merkmal am Netz (z. B. SSID geschwärzt, weil die Standortberechtigung
 * fehlt), passt die Regel nicht – das Netz gilt dann als unbekannt (Fail-safe).
 */
fun ruleMatches(r: Rule, f: Iface): Boolean {
    if (r.kind != f.kind) return false
    if (r.ssid != null && r.ssid != f.ssid) return false               // SSID: exakt, wie StrEq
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

/** Erste passende Regel (wie MatchRule). Zu schwache Regeln werden übersprungen. */
fun matchRule(rules: List<Rule>, f: Iface): Rule? =
    rules.firstOrNull { ruleStrongEnough(it) && ruleMatches(it, f) }

/**
 * Darf dieses Netz überhaupt als vertraut gelten? Zweite Verteidigungslinie,
 * unabhängig von den Regeln: Mobilfunk, sonstige Netze, offene/OWE/WEP-WLANs und
 * getaktete WLANs (Hotspot) nie.
 */
fun canBeTrusted(f: Iface): Boolean = when (f.kind) {
    Kind.ETHERNET -> true
    Kind.WIFI -> f.security?.isProtected == true && !f.metered
    Kind.MOBILE, Kind.OTHER -> false
}

/** Einstufung eines Netzes – Grundlage für decide() und den Bildschirm «Aktuelles Netz». */
fun classify(f: Iface, rules: List<Rule>, s: Settings): Verdict {
    val r = matchRule(rules, f)
    val trusted = r != null && r.tunnel == null && canBeTrusted(f)
    val want = when {
        trusted -> null
        r != null && r.tunnel != null -> r.tunnel
        else -> s.defaultTunnel        // unbekannt oder Regel greift nicht → Standardtunnel
    }
    return Verdict(f, r?.name, trusted, want)
}

// ------------------------------------------------------------ Entscheid

/**
 * Kernentscheid.
 *
 * @param stateKnown false, wenn der Netzzustand oder die Konfiguration unklar ist
 *                   (z. B. validate() meldet Fehler) → Fail-safe (F4)
 * @param portalLoginAllowed Benutzer hat «Portal-Anmeldung erlauben (5 min)» gewählt
 *
 * Regeln:
 *  - kein Netz → OFF (F3), mit no_network = on → ON; im Modus strikt nie OFF
 *  - mehrere Netze (F5): OFF nur, wenn ALLE vertraut sind; verschiedene Tunnel → Standardtunnel
 *  - Schutz nötig, aber kein gültiger Tunnel → BLOCK (nie OFF)
 *  - Captive Portal → BLOCK, bis VALIDATED kommt (Windows: Tunnel aus; hier wäre das ein Leck)
 */
fun decide(
    ifaces: List<Iface>,
    rules: List<Rule>,
    s: Settings,
    stateKnown: Boolean = true,
    portalLoginAllowed: Boolean = false,
): Decision {
    if (!stateKnown) return protect(s, s.defaultTunnel, Reason.STATE_UNKNOWN, failSafe = true)

    // A5: nur Netze, die Verkehr tragen. Trägt keines Verkehr (z. B. WLAN ohne Internet
    // als einziges Netz), werden alle bewertet – lieber zu viel Schutz als zu wenig.
    val relevant = ifaces.filter { it.carriesTraffic }.ifEmpty { ifaces }

    if (relevant.isEmpty()) {
        return when {
            s.noNetworkOn -> protect(s, s.defaultTunnel, Reason.NO_NETWORK)
            s.mode == Mode.STRIKT -> Decision(Target.BLOCK, null, Reason.NO_NETWORK)
            else -> Decision(Target.OFF, null, Reason.NO_NETWORK)
        }
    }

    val verdicts = relevant.map { classify(it, rules, s) }
    val wanted = verdicts.filter { !it.trusted }

    if (wanted.isEmpty()) {
        return if (s.mode == Mode.STRIKT) {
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

    // Captive Portal (Hotel, Zug): Anmeldung ist nur ohne Tunnel und ohne Sperre möglich.
    if (d.target == Target.ON && relevant.any { it.captive && !it.validated }) {
        return if (portalLoginAllowed && s.mode == Mode.SPARSAM) {
            Decision(Target.OFF, null, Reason.CAPTIVE_LOGIN, captiveHold = true, verdicts = verdicts)
        } else {
            Decision(Target.BLOCK, null, Reason.CAPTIVE, captiveHold = true, verdicts = verdicts)
        }
    }
    return d
}

/** ON mit [tunnel], wenn er existiert; sonst BLOCK. Schutz fällt nie auf OFF zurück. */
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

// ------------------------------------------------------------ Netzschlüssel

/**
 * Fingerabdruck der relevanten Netze (FNV-1a, 64 Bit, wie NetFingerprint).
 * Manuelles Schalten gilt, bis sich dieser Wert ändert; jede Änderung löst BLOCK aus.
 *
 * Die BSSID fliesst bewusst NICHT ein: Roaming zwischen Access Points ist kein
 * Netzwechsel (A7). VALIDATED/CAPTIVE fliessen ebenfalls nicht ein, sonst würde jedes
 * Flattern der Validierung als neues Netz gelten. Reihenfolge der Callbacks spielt
 * keine Rolle (sortiert nach Handle).
 */
fun netFingerprint(ifaces: List<Iface>): Long {
    var h = -0x340d631b7bdddcdbL          // 14695981039346656037 als Long (FNV-Offset)
    fun mix(v: Int) { h = (h xor v.toLong()) * 0x100000001b3L }
    fun mixStr(s: String?) { s?.forEach { mix(it.code) }; mix(0xFF) }

    val relevant = ifaces.filter { it.carriesTraffic }.ifEmpty { ifaces }
    for (f in relevant.sortedBy { it.handle }) {
        mix(f.kind.ordinal + 1)
        mix((f.handle ushr 32).toInt()); mix(f.handle.toInt())
        mixStr(f.ssid)
        mix(f.security?.ordinal ?: -1)
        mixStr(f.gatewayIp?.lowercase())
        f.dnsDomains.map { normDns(it) }.sorted().forEach { mixStr(it) }
        mix(0xFE)
    }
    return h
}

// ------------------------------------------------------------ Übergänge

/**
 * Was der Dienst jetzt sofort tun soll und was erst nach der Entprellung.
 * @param now   sofort anwenden (null = nichts)
 * @param later nach [Settings.debounceMs] Ruhe neu bewerten und anwenden (null = nichts)
 */
data class Plan(val now: Target?, val later: Target?)

/**
 * Asymmetrische Regel (verbindlich): Mehr Schutz greift sofort, weniger Schutz erst
 * nach Entprellung und positiver Einstufung (A6, A9).
 *  - neues oder geändertes Netz aus OFF → sofort BLOCK, danach Entscheid
 *  - neues oder geändertes Netz aus ON → ON bleibt (schon geschützt, kein Leck möglich;
 *    WireGuard roamt selbst), danach Entscheid. Entscheid 28.11.2026: vermeidet einen
 *    unnötigen Abbruch des laufenden Tunnels bei jedem Netzwechsel.
 *  - Entscheid BLOCK → sofort
 *  - von OFF zu ON (gleiches Netz) → sofort BLOCK, ON nach Entprellung
 *  - alles, was Schutz senkt (BLOCK→ON, BLOCK→OFF, ON→OFF) → nach Entprellung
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

/** Backoff nach gescheitertem Tunnel-Start: 30 s, 2 min, danach 10 min. BLOCK bleibt. */
fun backoffMs(attempt: Int): Long = when {
    attempt <= 0 -> 30_000L
    attempt == 1 -> 120_000L
    else -> 600_000L
}

// ------------------------------------------------------------ Vergleiche

/** DNS-Namen ohne Gross/Klein und ohne abschliessenden Punkt (wie StrIEq). */
internal fun normDns(s: String): String = s.trimEnd('.').lowercase()

internal fun dnsEq(a: String, b: String): Boolean = normDns(a) == normDns(b)

/** IP-Adressen textuell, IPv6 ohne Gross/Klein; fehlende Adresse passt nie. */
internal fun ipEq(rule: String, actual: String?): Boolean =
    actual != null && rule.lowercase() == actual.lowercase()
