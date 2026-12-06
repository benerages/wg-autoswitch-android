package ch.wgautoswitch.android.store

import ch.wgautoswitch.decide.isValidIp
import ch.wgautoswitch.decide.isValidTunnelName
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address

/**
 * Parses and checks a wg-quick configuration from a .conf file, the clipboard, a QR code
 * or the editor. Parsing is done by the official library (Config.parse); this object adds
 * the size limit and the checks that matter for WG-AutoSwitch (kill switch, battery, BLOCK).
 *
 * No Android imports: unit-testable on the JVM.
 */
object TunnelImport {

    /** Upper bound for a single configuration. Real configs are well below 2 KiB. */
    const val MAX_BYTES = 16 * 1024

    sealed interface Result {
        /** [config] is valid; [warnings] are shown before saving, they do not block it. */
        data class Ok(val config: Config, val warnings: List<Warning>) : Result
        data class Failed(val failure: Failure, val detail: String? = null) : Result
    }

    enum class Failure {
        EMPTY,
        TOO_LARGE,
        /** Contains NUL or other control characters that never occur in a wg-quick file. */
        NOT_TEXT,
        /** Rejected by Config.parse; detail names section, field and reason. */
        INVALID_CONFIG,
        /** No [Peer] section – nothing to connect to. */
        NO_PEER,
        /** The selected file could not be read. */
        READ_FAILED,
    }

    sealed interface Warning {
        /** PersistentKeepalive wakes the device: 25 s = 144 wakeups per hour. */
        data class KeepaliveSet(val seconds: Int) : Warning

        /** Endpoint is a hostname; DNS is swallowed in BLOCK, so the tunnel may fail to start. */
        data class EndpointIsHostname(val host: String) : Warning

        /** AllowedIPs lack 0.0.0.0/0 or ::/0 – traffic outside them bypasses the tunnel. */
        data class NotFullTunnel(val missingIpv4: Boolean, val missingIpv6: Boolean) : Warning

        /** Excluded apps bypass the tunnel (kill switch does not cover them). */
        data class ExcludedApps(val count: Int) : Warning

        /** Only the listed apps use the tunnel; all others bypass it. */
        data class IncludedApps(val count: Int) : Warning

        /** No DNS server in [Interface]; name lookups may fail or leave the tunnel. */
        data object NoDns : Warning
    }

    fun parse(text: String): Result {
        if (text.isBlank()) return Result.Failed(Failure.EMPTY)
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) return Result.Failed(Failure.TOO_LARGE)
        if (text.any { it.isISOControl() && it != '\n' && it != '\r' && it != '\t' }) {
            return Result.Failed(Failure.NOT_TEXT)
        }

        val config = try {
            Config.parse(ByteArrayInputStream(bytes))
        } catch (e: BadConfigException) {
            return Result.Failed(Failure.INVALID_CONFIG, "${e.section.name}: ${e.location.name} (${e.reason.name})")
        } catch (e: IOException) {
            return Result.Failed(Failure.INVALID_CONFIG, e.javaClass.simpleName)
        } finally {
            bytes.fill(0)
        }
        if (config.peers.isEmpty()) return Result.Failed(Failure.NO_PEER)
        return Result.Ok(config, warningsFor(config))
    }

    fun warningsFor(config: Config): List<Warning> {
        val w = mutableListOf<Warning>()
        val iface = config.`interface`

        config.peers.mapNotNull { it.persistentKeepalive.orElse(null) }.filter { it > 0 }.minOrNull()?.let {
            w += Warning.KeepaliveSet(it)
        }
        config.peers.mapNotNull { it.endpoint.orElse(null)?.host?.removeSurrounding("[", "]") }
            .firstOrNull { !isValidIp(it) }
            ?.let { w += Warning.EndpointIsHostname(it) }

        val nets = config.peers.flatMap { it.allowedIps }
        val full4 = nets.any { it.mask == 0 && it.address is Inet4Address }
        val full6 = nets.any { it.mask == 0 && it.address is Inet6Address }
        if (!full4 || !full6) w += Warning.NotFullTunnel(missingIpv4 = !full4, missingIpv6 = !full6)

        if (iface.excludedApplications.isNotEmpty()) w += Warning.ExcludedApps(iface.excludedApplications.size)
        if (iface.includedApplications.isNotEmpty()) w += Warning.IncludedApps(iface.includedApplications.size)
        if (iface.dnsServers.isEmpty()) w += Warning.NoDns
        return w
    }

    /**
     * Suggests a tunnel name from a file name ("wg-home.conf" → "wg-home"): keeps the
     * allowed characters, cuts to 15. Returns null if nothing valid remains.
     */
    fun suggestName(fileName: String): String? {
        val base = fileName.substringAfterLast('/').removeSuffix(".conf")
        val cleaned = base.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "_=+.-" }.take(15)
        return cleaned.takeIf { isValidTunnelName(it) }
    }

    private val POSITIVE_KEEPALIVE = Regex("""(?im)^[ \t]*PersistentKeepalive[ \t]*=[ \t]*0*[1-9]\d*[ \t]*\r?\n?""")

    /** true if the configuration text sets PersistentKeepalive to a positive number of seconds. */
    fun hasPositiveKeepalive(text: String): Boolean = POSITIVE_KEEPALIVE.containsMatchIn(text)

    /** Removes positive PersistentKeepalive lines (WireGuard defaults to 0 / off, saving battery). */
    fun stripKeepalive(text: String): String = POSITIVE_KEEPALIVE.replace(text, "")
}
