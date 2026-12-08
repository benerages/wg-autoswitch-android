package ch.wgautoswitch.android.net

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TlsProberTest {

    @Test fun hexRoundTripAndValidation() {
        val hex = "0123456789abcdef".repeat(4)
        val bytes = assertNotNull(TlsProber.hexToBytes(hex))
        assertEquals(32, bytes.size)
        assertEquals(hex, TlsProber.bytesToHex(bytes))

        assertNull(TlsProber.hexToBytes("short"))
        assertNull(TlsProber.hexToBytes("g".repeat(64)))
        assertNull(TlsProber.hexToBytes("a".repeat(63)))
        assertNull(TlsProber.hexToBytes("a".repeat(65)))
    }

    @Test fun spkiSha256IsDeterministic32Bytes() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val cert = StubCert(kp.public)
        val d1 = TlsProber.spkiSha256(cert)
        val d2 = TlsProber.spkiSha256(cert)
        assertEquals(32, d1.size)
        assertContentEquals(d1, d2)
        assertEquals(64, TlsProber.bytesToHex(d1).length)
    }

    private class StubCert(private val pub: PublicKey) : X509Certificate() {
        override fun getPublicKey(): PublicKey = pub
        override fun getEncoded(): ByteArray = ByteArray(0)
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun toString(): String = "StubCert"
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getIssuerDN(): Principal = Principal { "CN=Test" }
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getSubjectDN(): Principal = Principal { "CN=Test" }
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = ByteArray(0)
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
    }
}
