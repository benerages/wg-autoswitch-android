package ch.wgautoswitch.android.store

import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Mac
import ch.wgautoswitch.decide.Mode
import ch.wgautoswitch.decide.Rule
import ch.wgautoswitch.decide.Security
import ch.wgautoswitch.decide.Settings
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Reads and writes rules.json – the Android counterpart of config.ini on Windows.
 * org.json is part of the Android platform: no extra dependency.
 *
 * Format (version 1):
 * ```
 * { "version": 1,
 *   "general": { "default_tunnel": "wg-home", "debounce_ms": 2500,
 *                "no_network": "off", "unknown": "on", "mode": "frugal" },
 *   "rules": [
 *     { "name": "home-wlan", "type": "wifi", "tunnel": "none",
 *       "ssid": "MyWiFi", "bssid": "00:11:22:33:44:55", "security": "wpa3" },
 *     { "name": "home-lan", "type": "ethernet", "tunnel": "none",
 *       "dns_suffix": "home.lan", "gateway_ip": "192.168.1.1" } ] }
 * ```
 * "bssid" is a string or a list of strings (mesh); 4–5 octets are a prefix.
 * "tunnel": "none" = trusted network. "unknown" only accepts "on" (fail-safe is fixed).
 *
 * Decoding is strict: unknown keys, wrong types and invalid values are errors, so a typo
 * ("bsid") can never silently weaken a rule. Semantic checks (rule strength, missing
 * tunnels) are done afterwards by decide's validate().
 */
object RulesCodec {

    const val VERSION = 1

    /** Upper bound for rules.json (32 rules need far less). */
    const val MAX_CHARS = 64 * 1024

    /** Everything stored in rules.json. [mode] is the user's preference; strict is forced by lockdown. */
    data class RulesFile(
        val defaultTunnel: String? = null,
        val debounceMs: Long = Settings.DEFAULT_DEBOUNCE_MS,
        val noNetworkOn: Boolean = false,
        val mode: Mode = Mode.FRUGAL,
        val autoPortalLogin: Boolean = false,
        val rules: List<Rule> = emptyList(),
    ) {
        /** Settings for decide(); [tunnels] come from the tunnel store, [lockdown] from VpnService. */
        fun settings(tunnels: Set<String>, lockdown: Boolean) = Settings(
            defaultTunnel = defaultTunnel,
            tunnels = tunnels,
            noNetworkOn = noNetworkOn,
            mode = if (lockdown) Mode.STRICT else mode,
            debounceMs = debounceMs,
            autoPortalLogin = autoPortalLogin,
        )
    }

    sealed interface Result {
        data class Ok(val file: RulesFile) : Result
        /** [path] points at the offending value, e.g. "rules[2].bssid". */
        data class Failed(val code: Code, val path: String) : Result
    }

    enum class Code { TOO_LARGE, NOT_JSON, UNSUPPORTED_VERSION, MISSING_KEY, UNKNOWN_KEY, WRONG_TYPE, INVALID_VALUE }

    private class Fail(val code: Code, val path: String) : Exception()

    // ------------------------------------------------------------ decode

    fun decode(text: String): Result {
        if (text.length > MAX_CHARS) return Result.Failed(Code.TOO_LARGE, "")
        val root = try {
            JSONTokener(text).nextValue() as? JSONObject ?: return Result.Failed(Code.NOT_JSON, "")
        } catch (_: JSONException) {
            return Result.Failed(Code.NOT_JSON, "")
        }
        return try {
            Result.Ok(decodeRoot(root))
        } catch (f: Fail) {
            Result.Failed(f.code, f.path)
        }
    }

    private fun decodeRoot(o: JSONObject): RulesFile {
        onlyKeys(o, "", setOf("version", "general", "rules"))
        val version = int(o, "version", "") ?: throw Fail(Code.MISSING_KEY, "version")
        if (version != VERSION) throw Fail(Code.UNSUPPORTED_VERSION, "version")

        val g = obj(o, "general", "") ?: JSONObject()
        onlyKeys(g, "general", setOf("default_tunnel", "debounce_ms", "no_network", "unknown", "mode", "auto_portal_login"))
        val noNetwork = str(g, "no_network", "general") ?: "off"
        if (noNetwork != "off" && noNetwork != "on") throw Fail(Code.INVALID_VALUE, "general.no_network")
        val unknown = str(g, "unknown", "general") ?: "on"
        if (unknown != "on") throw Fail(Code.INVALID_VALUE, "general.unknown")
        val mode = when (str(g, "mode", "general") ?: "frugal") {
            "frugal" -> Mode.FRUGAL
            "strict" -> Mode.STRICT
            else -> throw Fail(Code.INVALID_VALUE, "general.mode")
        }
        val defaultTunnel = str(g, "default_tunnel", "general")?.takeUnless { it == "none" }
        val autoPortalLogin = bool(g, "auto_portal_login", "general") ?: false

        val arr = arr(o, "rules", "") ?: JSONArray()
        val rules = (0 until arr.length()).map { i ->
            val p = "rules[$i]"
            val r = arr.opt(i) as? JSONObject ?: throw Fail(Code.WRONG_TYPE, p)
            decodeRule(r, p)
        }
        return RulesFile(
            defaultTunnel = defaultTunnel,
            debounceMs = (int(g, "debounce_ms", "general") ?: Settings.DEFAULT_DEBOUNCE_MS.toInt()).toLong(),
            noNetworkOn = noNetwork == "on",
            mode = mode,
            autoPortalLogin = autoPortalLogin,
            rules = rules,
        )
    }

    private val RULE_KEYS = setOf(
        "name", "type", "tunnel", "ssid", "bssid", "security", "dns_suffix", "gateway_ip", "dhcp_server", "tls_pin",
    )

    private fun decodeRule(o: JSONObject, p: String): Rule {
        onlyKeys(o, p, RULE_KEYS)
        val name = str(o, "name", p) ?: throw Fail(Code.MISSING_KEY, "$p.name")
        val kind = when (str(o, "type", p) ?: throw Fail(Code.MISSING_KEY, "$p.type")) {
            "wifi" -> Kind.WIFI
            "ethernet" -> Kind.ETHERNET
            "mobile" -> Kind.MOBILE
            "other" -> Kind.OTHER
            else -> throw Fail(Code.INVALID_VALUE, "$p.type")
        }
        val tunnel = (str(o, "tunnel", p) ?: throw Fail(Code.MISSING_KEY, "$p.tunnel")).takeUnless { it == "none" }
        val bssids = when (val b = o.opt("bssid")) {
            null -> emptyList()
            is String -> listOf(mac(b, "$p.bssid"))
            is JSONArray -> (0 until b.length()).map { i ->
                mac(b.opt(i) as? String ?: throw Fail(Code.WRONG_TYPE, "$p.bssid[$i]"), "$p.bssid[$i]")
            }.also { if (it.isEmpty()) throw Fail(Code.INVALID_VALUE, "$p.bssid") }
            else -> throw Fail(Code.WRONG_TYPE, "$p.bssid")
        }
        val security = str(o, "security", p)?.let { s ->
            SECURITY_NAMES.entries.firstOrNull { it.value == s }?.key ?: throw Fail(Code.INVALID_VALUE, "$p.security")
        }
        return Rule(
            name = name, kind = kind, tunnel = tunnel,
            ssid = str(o, "ssid", p), bssids = bssids, security = security,
            dnsSuffix = str(o, "dns_suffix", p), gatewayIp = str(o, "gateway_ip", p),
            dhcpServer = str(o, "dhcp_server", p), tlsPin = str(o, "tls_pin", p),
        )
    }

    private fun mac(s: String, path: String): Mac = Mac.parse(s, allowPrefix = true) ?: throw Fail(Code.INVALID_VALUE, path)

    private fun onlyKeys(o: JSONObject, p: String, allowed: Set<String>) {
        for (k in o.keys()) if (k !in allowed) throw Fail(Code.UNKNOWN_KEY, if (p.isEmpty()) k else "$p.$k")
    }

    private fun path(p: String, k: String) = if (p.isEmpty()) k else "$p.$k"

    private fun str(o: JSONObject, k: String, p: String): String? = when (val v = o.opt(k)) {
        null -> null
        is String -> v.ifEmpty { throw Fail(Code.INVALID_VALUE, path(p, k)) }
        else -> throw Fail(Code.WRONG_TYPE, path(p, k))
    }

    private fun int(o: JSONObject, k: String, p: String): Int? = when (val v = o.opt(k)) {
        null -> null
        is Int -> v
        is Long -> if (v in 0..Int.MAX_VALUE) v.toInt() else throw Fail(Code.INVALID_VALUE, path(p, k))
        else -> throw Fail(Code.WRONG_TYPE, path(p, k))
    }

    private fun bool(o: JSONObject, k: String, p: String): Boolean? = when (val v = o.opt(k)) {
        null -> null
        is Boolean -> v
        else -> throw Fail(Code.WRONG_TYPE, path(p, k))
    }

    private fun obj(o: JSONObject, k: String, p: String): JSONObject? = when (val v = o.opt(k)) {
        null -> null
        is JSONObject -> v
        else -> throw Fail(Code.WRONG_TYPE, path(p, k))
    }

    private fun arr(o: JSONObject, k: String, p: String): JSONArray? = when (val v = o.opt(k)) {
        null -> null
        is JSONArray -> v
        else -> throw Fail(Code.WRONG_TYPE, path(p, k))
    }

    // ------------------------------------------------------------ encode

    private val SECURITY_NAMES = mapOf(
        Security.OPEN to "open", Security.OWE to "owe", Security.WEP to "wep",
        Security.WPA2 to "wpa2", Security.WPA3 to "wpa3", Security.ENTERPRISE to "enterprise",
        Security.UNKNOWN to "unknown",
    )

    private val KIND_NAMES = mapOf(
        Kind.WIFI to "wifi", Kind.ETHERNET to "ethernet", Kind.MOBILE to "mobile", Kind.OTHER to "other",
    )

    fun encode(f: RulesFile): String {
        val general = JSONObject()
            .put("default_tunnel", f.defaultTunnel ?: "none")
            .put("debounce_ms", f.debounceMs)
            .put("no_network", if (f.noNetworkOn) "on" else "off")
            .put("unknown", "on")
            .put("mode", if (f.mode == Mode.STRICT) "strict" else "frugal")
            .put("auto_portal_login", f.autoPortalLogin)
        val rules = JSONArray()
        for (r in f.rules) {
            val o = JSONObject()
                .put("name", r.name)
                .put("type", KIND_NAMES.getValue(r.kind))
                .put("tunnel", r.tunnel ?: "none")
            r.ssid?.let { o.put("ssid", it) }
            when (r.bssids.size) {
                0 -> Unit
                1 -> o.put("bssid", r.bssids.single().toString())
                else -> o.put("bssid", JSONArray(r.bssids.map { it.toString() }))
            }
            r.security?.let { o.put("security", SECURITY_NAMES.getValue(it)) }
            r.dnsSuffix?.let { o.put("dns_suffix", it) }
            r.gatewayIp?.let { o.put("gateway_ip", it) }
            r.dhcpServer?.let { o.put("dhcp_server", it) }
            r.tlsPin?.let { o.put("tls_pin", it) }
            rules.put(o)
        }
        return JSONObject().put("version", VERSION).put("general", general).put("rules", rules).toString(2)
    }
}
