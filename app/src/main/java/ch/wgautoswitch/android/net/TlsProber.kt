package ch.wgautoswitch.android.net

import android.annotation.SuppressLint
import android.net.Network
import ch.wgautoswitch.decide.TlsPin
import ch.wgautoswitch.decide.isValidIp
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Verifies or captures a server's TLS certificate SPKI SHA-256 pin directly over a specific
 * physical [Network] (no HTTP data sent, short timeout, fail-safe on any error).
 *
 * Security / Lint: neither TrustManager accepts arbitrary certificates – [PinVerifyTrustManager]
 * rejects every chain whose leaf SPKI hash does not match the pinned digest, and
 * [PinCaptureTrustManager] always aborts the handshake via [PinCapturedException] immediately
 * after hashing the leaf certificate.
 */
internal object TlsProber {

    private const val TIMEOUT_MS = 2_500

    sealed interface FetchResult {
        data class Ok(val pin: TlsPin) : FetchResult
        data object Unreachable : FetchResult
        data object TlsFailed : FetchResult
    }

    /**
     * Returns true iff [pin.host]:[pin.port] completes a TLS handshake on [network] and
     * presents a leaf certificate whose SPKI SHA-256 matches [pin.sha256Hex].
     */
    fun verify(
        network: Network,
        pin: TlsPin,
        protectSocket: ((Socket) -> Unit)? = null,
    ): Boolean {
        val expected = hexToBytes(pin.sha256Hex) ?: return false
        return try {
            handshake(network, pin.host, pin.port, PinVerifyTrustManager(expected), protectSocket)
            true
        } catch (_: IOException) {
            false
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    /**
     * Connects to [host]:[port] over [network], hashes the server's leaf SPKI, and aborts the
     * handshake before any application data could be exchanged.
     */
    fun fetchPin(
        network: Network,
        host: String,
        port: Int,
        protectSocket: ((Socket) -> Unit)? = null,
    ): FetchResult {
        return try {
            handshake(network, host, port, PinCaptureTrustManager(), protectSocket)
            FetchResult.TlsFailed
        } catch (e: Exception) {
            val captured = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<PinCapturedException>().firstOrNull()
            when {
                captured != null -> FetchResult.Ok(TlsPin(host, port, captured.sha256Hex))
                e is IOException && e !is javax.net.ssl.SSLException -> FetchResult.Unreachable
                else -> FetchResult.TlsFailed
            }
        }
    }

    private val dnsExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "wgas-dns").apply { isDaemon = true }
    }

    private fun resolveHost(network: Network, host: String, timeoutMs: Int): InetAddress {
        if (isValidIp(host)) return InetAddress.getByName(host)
        val future = dnsExecutor.submit(Callable { network.getAllByName(host).firstOrNull() })
        return try {
            future.get(timeoutMs.toLong(), TimeUnit.MILLISECONDS) ?: throw IOException("no address for $host")
        } catch (_: TimeoutException) {
            future.cancel(true)
            throw IOException("DNS lookup timed out for $host")
        } catch (e: ExecutionException) {
            throw (e.cause as? IOException) ?: IOException("DNS lookup failed for $host", e.cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("DNS lookup interrupted", e)
        }
    }

    private fun handshake(
        network: Network,
        host: String,
        port: Int,
        trustManager: X509TrustManager,
        protectSocket: ((Socket) -> Unit)?,
    ) {
        val deadlineNs = System.nanoTime() + TIMEOUT_MS * 1_000_000L
        fun remainingMs(): Int {
            val rem = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt()
            if (rem <= 0) throw IOException("TLS probe timed out")
            return rem
        }

        val addr = resolveHost(network, host, remainingMs())
        val raw = network.socketFactory.createSocket()
        var ssl: SSLSocket? = null
        try {
            protectSocket?.invoke(raw)
            raw.connect(InetSocketAddress(addr, port), remainingMs())
            raw.soTimeout = remainingMs()

            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(trustManager), null)
            ssl = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            ssl.soTimeout = remainingMs()
            if (!isValidIp(host)) {
                val params = ssl.sslParameters
                params.serverNames = listOf(SNIHostName(host))
                ssl.sslParameters = params
            }
            ssl.startHandshake()
        } finally {
            try {
                ssl?.close()
            } catch (_: IOException) {
            }
            try {
                raw.close()
            } catch (_: IOException) {
            }
        }
    }

    // Intentional: self-signed internal router certificates cannot use public system CAs;
    // checkServerTrusted strictly enforces exact SPKI SHA-256 pin equality and sends no app data.
    @SuppressLint("CustomX509TrustManager")
    private class PinVerifyTrustManager(private val expectedSpkiSha256: ByteArray) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("client certificates not supported")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("empty certificate chain")
            val digest = spkiSha256(leaf)
            if (!MessageDigest.isEqual(digest, expectedSpkiSha256)) {
                throw CertificateException("TLS pin mismatch")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // Intentional: unconditionally aborts the handshake via PinCapturedException right after hashing
    // the leaf SPKI so the user can review and pin the server certificate without trusting it.
    @SuppressLint("CustomX509TrustManager")
    private class PinCaptureTrustManager : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("client certificates not supported")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("empty certificate chain")
            throw PinCapturedException(bytesToHex(spkiSha256(leaf)))
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private class PinCapturedException(val sha256Hex: String) : CertificateException("pin captured")

    internal fun spkiSha256(cert: X509Certificate): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)

    internal fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    internal fun hexToBytes(hex: String): ByteArray? {
        if (hex.length != 64) return null
        val out = ByteArray(32)
        for (i in 0 until 32) {
            val hi = hex[i * 2].digitToIntOrNull(16) ?: return null
            val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
