package ch.wgautoswitch.android.store

import ch.wgautoswitch.android.store.BackupCodec.Code
import ch.wgautoswitch.decide.Kind
import ch.wgautoswitch.decide.Rule
import com.wireguard.config.Config
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Dummy keys (32 bytes, base64) – never used for a real connection. */
private const val PRIV = "yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk="
private const val PUB = "xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg="

private val CONF = """
    [Interface]
    PrivateKey = $PRIV
    Address = 10.10.10.2/32
    DNS = 10.10.10.1

    [Peer]
    PublicKey = $PUB
    AllowedIPs = 0.0.0.0/0, ::/0
    Endpoint = 203.0.113.10:51820
""".trimIndent()

class BackupCodecTest {

    private fun config(): Config = Config.parse(ByteArrayInputStream(CONF.toByteArray()))

    private val rules = RulesCodec.RulesFile(
        defaultTunnel = "wg-home",
        autoPortalLogin = true,
        rules = listOf(Rule(name = "home", kind = Kind.ETHERNET, tunnel = null, dnsSuffix = "home.lan")),
    )

    private fun deflate(json: String): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater()).use { it.write(json.toByteArray()) }
        return out.toByteArray()
    }

    private fun failed(bytes: ByteArray): BackupCodec.Result.Failed = assertIs(BackupCodec.decode(bytes))

    private fun payload(tunnels: JSONArray, version: Int = 1) = JSONObject()
        .put("version", version)
        .put("tunnels", tunnels)
        .put("rules", JSONObject(RulesCodec.encode(rules)))
        .toString()

    private fun tunnel(name: String, conf: String = CONF) = JSONObject().put("name", name).put("config", conf)

    @Test fun roundTrip() {
        val backup = BackupCodec.Backup(listOf(BackupCodec.Tunnel("wg-home", config()), BackupCodec.Tunnel("wg-443", config())), rules)
        val ok = assertIs<BackupCodec.Result.Ok>(BackupCodec.decode(BackupCodec.encode(backup)))
        assertEquals(listOf("wg-home", "wg-443"), ok.backup.tunnels.map { it.name })
        assertEquals(PRIV, ok.backup.tunnels[0].config.`interface`.keyPair.privateKey.toBase64())
        assertEquals(rules, ok.backup.rules)
    }

    @Test fun emptyBackupIsValid() {
        val ok = assertIs<BackupCodec.Result.Ok>(BackupCodec.decode(BackupCodec.encode(BackupCodec.Backup(emptyList(), RulesCodec.RulesFile()))))
        assertEquals(0, ok.backup.tunnels.size)
    }

    @Test fun garbageIsRejected() {
        assertEquals(Code.NOT_JSON, failed("not deflated".toByteArray()).code)
        assertEquals(Code.NOT_JSON, failed(deflate("[1, 2]")).code)
        assertEquals(Code.NOT_JSON, failed(ByteArray(0)).code)
    }

    @Test fun newerVersionIsRejected() {
        assertEquals(Code.UNSUPPORTED_VERSION, failed(deflate(payload(JSONArray(), version = 2))).code)
    }

    @Test fun invalidTunnelsRejectTheWholeBackup() {
        assertEquals(Code.INVALID_TUNNEL, failed(deflate(payload(JSONArray().put(tunnel("bad name!"))))).code)
        assertEquals(Code.INVALID_TUNNEL, failed(deflate(payload(JSONArray().put(tunnel("a")).put(tunnel("a"))))).code)
        assertEquals(Code.INVALID_TUNNEL, failed(deflate(payload(JSONArray().put(tunnel("a", "[Interface]\nnonsense"))))).code)
        assertEquals(Code.INVALID_TUNNEL, failed(deflate(payload(JSONArray().put(tunnel("a").put("extra", 1))))).code)
    }

    @Test fun tooManyTunnels() {
        val arr = JSONArray()
        repeat(17) { arr.put(tunnel("t$it")) }
        assertEquals(Code.TOO_MANY_TUNNELS, failed(deflate(payload(arr))).code)
    }

    @Test fun invalidRulesRejectTheWholeBackup() {
        val json = JSONObject(payload(JSONArray()))
        json.getJSONObject("rules").put("bsid", "typo")
        assertEquals(Code.INVALID_RULES, failed(deflate(json.toString())).code)
    }

    @Test fun inflatingIsCapped() {
        // 1 MiB of spaces compresses to about 1 KiB
        val bomb = deflate(" ".repeat(1024 * 1024))
        assertEquals(Code.TOO_LARGE, failed(bomb).code)
    }
}
