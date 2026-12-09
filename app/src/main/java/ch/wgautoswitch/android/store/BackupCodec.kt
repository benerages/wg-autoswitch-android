package ch.wgautoswitch.android.store

import ch.wgautoswitch.decide.MAX_TUNNELS
import ch.wgautoswitch.decide.isValidTunnelName
import com.wireguard.config.Config
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Content of a full backup: every tunnel (wg-quick text including the private key) and the
 * complete rules.json. [BackupCrypto] encrypts the bytes produced here; this object only
 * handles the plain content, so the same payload can later travel through another channel.
 *
 * Payload (version 1), deflate-compressed UTF-8 JSON:
 * ```
 * { "version": 1,
 *   "tunnels": [ { "name": "wg-home", "config": "[Interface]\nPrivateKey = …" } ],
 *   "rules": { …rules.json, see RulesCodec… } }
 * ```
 * Decoding is strict like [RulesCodec]: unknown keys, duplicate or invalid tunnel names and
 * configurations that [TunnelImport] rejects make the whole backup invalid – nothing is
 * imported half. Inflating is capped, so a crafted file cannot exhaust memory.
 *
 * No Android imports: unit-testable on the JVM.
 */
object BackupCodec {

    const val VERSION = 1

    /** Upper bound for the inflated JSON: 16 tunnels × 16 KiB + 64 KiB rules, with headroom. */
    const val MAX_PLAIN_BYTES = 512 * 1024

    data class Tunnel(val name: String, val config: Config)

    data class Backup(val tunnels: List<Tunnel>, val rules: RulesCodec.RulesFile)

    sealed interface Result {
        data class Ok(val backup: Backup) : Result
        data class Failed(val code: Code, val detail: String = "") : Result
    }

    enum class Code { NOT_JSON, TOO_LARGE, UNSUPPORTED_VERSION, INVALID_TUNNEL, TOO_MANY_TUNNELS, INVALID_RULES }

    private class Fail(val code: Code, val detail: String = "") : Exception()

    fun encode(b: Backup): ByteArray {
        val tunnels = JSONArray()
        for (t in b.tunnels) tunnels.put(JSONObject().put("name", t.name).put("config", t.config.toWgQuickString()))
        val json = JSONObject()
            .put("version", VERSION)
            .put("tunnels", tunnels)
            .put("rules", JSONObject(RulesCodec.encode(b.rules)))
            .toString()
        val plain = json.toByteArray(Charsets.UTF_8)
        try {
            return deflate(plain)
        } finally {
            plain.fill(0)
        }
    }

    fun decode(compressed: ByteArray): Result {
        val plain = try {
            inflate(compressed)
        } catch (f: Fail) {
            return Result.Failed(f.code, f.detail)
        }
        try {
            val root = try {
                JSONTokener(String(plain, Charsets.UTF_8)).nextValue() as? JSONObject
                    ?: return Result.Failed(Code.NOT_JSON)
            } catch (_: JSONException) {
                return Result.Failed(Code.NOT_JSON)
            }
            return try {
                Result.Ok(decodeRoot(root))
            } catch (f: Fail) {
                Result.Failed(f.code, f.detail)
            }
        } finally {
            plain.fill(0)
        }
    }

    private fun decodeRoot(o: JSONObject): Backup {
        for (k in o.keys()) if (k !in ROOT_KEYS) throw Fail(Code.NOT_JSON, k)
        if (o.opt("version") != VERSION) throw Fail(Code.UNSUPPORTED_VERSION)

        val arr = o.opt("tunnels") as? JSONArray ?: throw Fail(Code.INVALID_TUNNEL, "tunnels")
        if (arr.length() > MAX_TUNNELS) throw Fail(Code.TOO_MANY_TUNNELS)
        val seen = HashSet<String>()
        val tunnels = (0 until arr.length()).map { i ->
            val t = arr.opt(i) as? JSONObject ?: throw Fail(Code.INVALID_TUNNEL, "tunnels[$i]")
            for (k in t.keys()) if (k !in TUNNEL_KEYS) throw Fail(Code.INVALID_TUNNEL, "tunnels[$i].$k")
            val name = t.opt("name") as? String ?: throw Fail(Code.INVALID_TUNNEL, "tunnels[$i].name")
            if (!isValidTunnelName(name) || !seen.add(name)) throw Fail(Code.INVALID_TUNNEL, name)
            val text = t.opt("config") as? String ?: throw Fail(Code.INVALID_TUNNEL, name)
            when (val r = TunnelImport.parse(text)) {
                is TunnelImport.Result.Ok -> Tunnel(name, r.config)
                is TunnelImport.Result.Failed -> throw Fail(Code.INVALID_TUNNEL, name)
            }
        }

        val rulesObj = o.opt("rules") as? JSONObject ?: throw Fail(Code.INVALID_RULES, "rules")
        val rules = when (val r = RulesCodec.decode(rulesObj.toString())) {
            is RulesCodec.Result.Ok -> r.file
            is RulesCodec.Result.Failed -> throw Fail(Code.INVALID_RULES, "${r.code.name} ${r.path}".trim())
        }
        return Backup(tunnels, rules)
    }

    private val ROOT_KEYS = setOf("version", "tunnels", "rules")
    private val TUNNEL_KEYS = setOf("name", "config")

    private fun deflate(plain: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        try {
            d.setInput(plain)
            d.finish()
            val out = ByteArrayOutputStream(plain.size / 2 + 64)
            val buf = ByteArray(4096)
            while (!d.finished()) out.write(buf, 0, d.deflate(buf))
            return out.toByteArray()
        } finally {
            d.end()
        }
    }

    private fun inflate(compressed: ByteArray): ByteArray {
        val inf = Inflater()
        try {
            inf.setInput(compressed)
            val out = ByteArrayOutputStream(compressed.size * 3)
            val buf = ByteArray(4096)
            while (!inf.finished()) {
                val n = try {
                    inf.inflate(buf)
                } catch (_: DataFormatException) {
                    throw Fail(Code.NOT_JSON)
                }
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) throw Fail(Code.NOT_JSON)
                if (out.size() + n > MAX_PLAIN_BYTES) throw Fail(Code.TOO_LARGE)
                out.write(buf, 0, n)
            }
            if (inf.remaining > 0) throw Fail(Code.NOT_JSON)
            return out.toByteArray()
        } finally {
            inf.end()
        }
    }
}
