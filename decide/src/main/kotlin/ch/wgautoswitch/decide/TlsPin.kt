package ch.wgautoswitch.decide

/*
 * Pinned TLS server certificate reference for trusted networks with many access points.
 * Format: "<host>:<port>#sha256=<64 lowercase hex chars>" (IPv6 host wrapped in "[...]").
 * The hash is the SHA-256 digest of the server certificate's SubjectPublicKeyInfo (SPKI).
 *
 * Pure Kotlin, no Android imports – unit-testable on the JVM.
 */
data class TlsPin(val host: String, val port: Int, val sha256Hex: String) {

    /** Canonical string stored in Rule.tlsPin and rules.json. */
    fun format(): String {
        val h = if (':' in host) "[$host]" else host
        return "$h:$port#sha256=$sha256Hex"
    }

    /** Short fingerprint for display: first 8 and last 8 hex chars in colon-separated pairs. */
    fun shortFingerprint(): String {
        val head = sha256Hex.substring(0, 8).chunked(2).joinToString(":")
        val tail = sha256Hex.substring(56, 64).chunked(2).joinToString(":")
        return "$head:…:$tail"
    }

    /** Display target "host:port" (with brackets around IPv6). */
    fun endpoint(): String = if (':' in host) "[$host]:$port" else "$host:$port"

    companion object {
        const val DEFAULT_PORT = 443
        private const val MARKER = "#sha256="

        /**
         * Parses "<host>:<port>#sha256=<64 hex>". Returns null for invalid strings or legacy
         * opaque pin ids (which fail safe: no TLS probe runs for them).
         */
        fun parse(s: String): TlsPin? {
            val idx = s.indexOf(MARKER)
            if (idx <= 0) return null
            val endpoint = s.substring(0, idx)
            val hex = s.substring(idx + MARKER.length).lowercase()
            if (hex.length != 64 || !hex.all { it in '0'..'9' || it in 'a'..'f' }) return null
            val (host, port) = parseEndpoint(endpoint, defaultPort = null) ?: return null
            return TlsPin(host, port, hex)
        }

        /**
         * Parses user input like "192.168.1.1", "192.168.1.1:8443", "router.home.lan",
         * "https://router.home.lan:8443/path", or "[fe80::1]:443".
         */
        fun parseEndpoint(raw: String, defaultPort: Int? = DEFAULT_PORT): Pair<String, Int>? {
            var s = raw.trim()
            if (s.startsWith("https://", ignoreCase = true)) s = s.substring(8)
            else if (s.startsWith("http://", ignoreCase = true)) s = s.substring(7)
            s = s.substringBefore('/').trim()
            if (s.isEmpty()) return null

            val host: String
            val portStr: String?
            if (s.startsWith('[')) {
                val close = s.indexOf(']')
                if (close <= 1) return null
                host = s.substring(1, close)
                val rest = s.substring(close + 1)
                portStr = when {
                    rest.isEmpty() -> null
                    rest.startsWith(':') -> rest.substring(1)
                    else -> return null
                }
            } else {
                val firstColon = s.indexOf(':')
                val lastColon = s.lastIndexOf(':')
                if (firstColon < 0) {
                    host = s
                    portStr = null
                } else if (firstColon == lastColon) {
                    host = s.substring(0, firstColon)
                    portStr = s.substring(firstColon + 1)
                } else {
                    // Bare IPv6 literal without brackets (no port)
                    host = s
                    portStr = null
                }
            }

            if (host.isEmpty()) return null
            val hostOk = isValidIp(host) || (isValidDnsSuffix(host) && !host.startsWith('.') && !host.endsWith('-'))
            if (!hostOk) return null

            val port = if (portStr == null) {
                defaultPort ?: return null
            } else {
                val p = portStr.toIntOrNull() ?: return null
                if (p !in 1..65535) return null
                p
            }
            return host to port
        }
    }
}
