package ch.wgautoswitch.android.store

import java.security.interfaces.ECPublicKey
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Base45Test {

    @Test fun rfc9285Vectors() {
        assertEquals("BB8", Base45.encode("AB".toByteArray()))
        assertEquals("%69 VD92EX0", Base45.encode("Hello!!".toByteArray()))
        assertEquals("UJCLQE7W581", Base45.encode("base-45".toByteArray()))
        assertContentEquals("ietf!".toByteArray(), Base45.decode("QED8WEX0"))
    }

    @Test fun roundTripAllLengths() {
        for (n in 0..40) {
            val b = Random(n).nextBytes(n)
            assertContentEquals(b, Base45.decode(Base45.encode(b)))
        }
    }

    @Test fun invalidInput() {
        assertNull(Base45.decode("A"))          // impossible length
        assertNull(Base45.decode("ab"))         // lower case is not in the alphabet
        assertNull(Base45.decode("GGW"))        // 65535 < value
        assertNull(Base45.decode("::"))         // 255 < value
    }
}

class TransferCryptoTest {

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun hkdfMatchesRfc5869Case1() {
        val okm = TransferCrypto.hkdfSha256(
            ikm = hex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
            salt = hex("000102030405060708090a0b0c"),
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertContentEquals(
            hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"),
            okm,
        )
    }

    @Test fun onlyTheReceiverCanOpen() {
        val receiver = TransferCrypto.newKeyPair()
        val pub = TransferCrypto.encodePublic(receiver.public as ECPublicKey)
        val plain = "tunnels and rules".toByteArray()
        val blob = TransferCrypto.seal(plain, pub)
        assertContentEquals(plain, TransferCrypto.open(blob, receiver))
        assertFailsWith<TransferCrypto.WrongKey> { TransferCrypto.open(blob, TransferCrypto.newKeyPair()) }
    }

    @Test fun everyModifiedByteIsDetected() {
        val receiver = TransferCrypto.newKeyPair()
        val blob = TransferCrypto.seal(ByteArray(20), TransferCrypto.encodePublic(receiver.public as ECPublicKey))
        for (i in 7 until blob.size) {
            val bad = blob.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            // A changed sender key is either not on the curve or yields another secret
            val e = runCatching { TransferCrypto.open(bad, receiver) }.exceptionOrNull()
            assertTrue(e is TransferCrypto.WrongKey || e is TransferCrypto.Invalid, "byte $i: $e")
        }
    }

    @Test fun pointsOffTheCurveAreRejected() {
        val receiver = TransferCrypto.newKeyPair()
        val pub = TransferCrypto.encodePublic(receiver.public as ECPublicKey)
        val offCurve = pub.copyOf().also { it[64] = (it[64].toInt() xor 1).toByte() }
        assertFailsWith<TransferCrypto.Invalid> { TransferCrypto.seal(ByteArray(1), offCurve) }
        assertFailsWith<TransferCrypto.Invalid> { TransferCrypto.seal(ByteArray(1), pub.copyOf(64)) }
        val compressed = pub.copyOf().also { it[0] = 2 }
        assertFailsWith<TransferCrypto.Invalid> { TransferCrypto.seal(ByteArray(1), compressed) }
    }

    @Test fun otherDataIsInvalid() {
        val receiver = TransferCrypto.newKeyPair()
        assertFailsWith<TransferCrypto.Invalid> { TransferCrypto.open(ByteArray(10), receiver) }
        assertFailsWith<TransferCrypto.Invalid> { TransferCrypto.open(ByteArray(200), receiver) }
    }
}

class TransferQrTest {

    @Test fun keyCodeRoundTrip() {
        val pub = TransferCrypto.encodePublic(TransferCrypto.newKeyPair().public as ECPublicKey)
        val text = TransferQr.keyText(pub)
        assertTrue(text.all { it in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:" }, text)
        assertContentEquals(pub, TransferQr.parseKey(text))
        assertNull(TransferQr.parseKey("[Interface]"))
        assertNull(TransferQr.parseKey("WGK1:" + Base45.encode(ByteArray(10))))
    }

    @Test fun framesReassembleInAnyOrderWithRepeats() {
        val blob = Random(1).nextBytes(TransferQr.FRAME_BYTES * 3 + 17)
        val frames = assertNotNull(TransferQr.frames(blob))
        assertEquals(4, frames.size)
        frames.forEach { f -> assertTrue(f.all { it in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ \$%*+-./:" }) }
        val a = TransferQr.Assembler()
        assertEquals(TransferQr.Assembler.Result.Progress(1, 4), a.add(frames[2]))
        assertEquals(TransferQr.Assembler.Result.Progress(1, 4), a.add(frames[2]))
        a.add(frames[0])
        a.add(frames[3])
        val done = assertIs<TransferQr.Assembler.Result.Complete>(a.add(frames[1]))
        assertContentEquals(blob, done.blob)
    }

    @Test fun aNewTransferStartsOver() {
        val first = assertNotNull(TransferQr.frames(Random(2).nextBytes(700)))
        val second = assertNotNull(TransferQr.frames(Random(3).nextBytes(700)))
        val a = TransferQr.Assembler()
        a.add(first[0])
        a.add(first[1])
        assertEquals(TransferQr.Assembler.Result.Progress(1, 3), a.add(second[0]))
    }

    @Test fun foreignCodesAreIgnored() {
        val a = TransferQr.Assembler()
        assertEquals(TransferQr.Assembler.Result.NotAFrame, a.add("[Interface]\nPrivateKey = x"))
        assertEquals(TransferQr.Assembler.Result.NotAFrame, a.add("WGT1:ABCDEF:2:1:BB8"))
        assertEquals(TransferQr.Assembler.Result.NotAFrame, a.add("WGT1:ABCDEF:1:999:BB8"))
        assertEquals(TransferQr.Assembler.Result.NotAFrame, a.add("WGT1:ABCDEF:1:1:"))
    }

    @Test fun tooLargeForQr() {
        assertNull(TransferQr.frames(ByteArray(TransferQr.FRAME_BYTES * TransferQr.MAX_FRAMES + 1)))
        assertNull(TransferQr.frames(ByteArray(0)))
    }
}
