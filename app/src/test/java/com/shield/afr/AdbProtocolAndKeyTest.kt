package com.shield.afr

import com.shield.afr.adb.AdbKeyStore
import com.shield.afr.adb.AdbProtocol
import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AdbProtocolAndKeyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun packetRoundTripAndChecksum() {
        val original = AdbProtocol.openPacket(7, "shell:dumpsys display")
        val encoded = AdbProtocol.encodePacket(original)
        val decoded = AdbProtocol.readPacket(ByteArrayInputStream(encoded))
        assertEquals(original, decoded)
        assertEquals(AdbProtocol.A_OPEN, decoded.command)
        assertEquals(7, decoded.arg0)
        assertEquals("shell:dumpsys display\u0000", String(decoded.payload, Charsets.UTF_8))
    }

    @Test
    fun mincryptPublicKeyFormatAndPersistence() {
        val dir = tempFolder.newFolder("adb_keys")
        val ks1 = AdbKeyStore(dir)
        val kp1 = ks1.getOrCreateKeyPair()
        val payload1 = ks1.getAdbPublicKeyPayload()

        // Reload from disk must produce the exact same key
        val ks2 = AdbKeyStore(dir)
        val kp2 = ks2.getOrCreateKeyPair()
        val payload2 = ks2.getAdbPublicKeyPayload()
        assertArrayEquals(kp1.public.encoded, kp2.public.encoded)
        assertArrayEquals(payload1, payload2)

        val text = String(payload1, Charsets.UTF_8).trimEnd('\u0000')
        val parts = text.split(" ")
        assertEquals(2, parts.size)
        assertEquals(AdbKeyStore.KEY_NAME, parts[1])

        val raw = Base64.getDecoder().decode(parts[0])
        assertEquals(524, raw.size) // 4 + 4 + 256 + 256 + 4

        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val words = buf.int
        assertEquals(64, words)
        val n0Inv = buf.int.toLong() and 0xFFFFFFFFL
        val nLe = ByteArray(256).also { buf.get(it) }
        val rrLe = ByteArray(256).also { buf.get(it) }
        val exp = buf.int.toLong() and 0xFFFFFFFFL

        val pub = kp1.public as RSAPublicKey
        assertEquals(pub.publicExponent.toLong(), exp)

        val nCheck = BigInteger(1, nLe.reversedArray())
        assertEquals(pub.modulus, nCheck)

        // Verify n0inv: (n * n0inv) mod 2^32 == -1 mod 2^32 == 0xFFFFFFFF
        val r32 = BigInteger.ONE.shiftLeft(32)
        val product = pub.modulus.mod(r32).multiply(BigInteger.valueOf(n0Inv)).mod(r32)
        assertEquals(r32.subtract(BigInteger.ONE), product)

        // Verify rr == (2^2048)^2 mod n
        val r = BigInteger.ONE.shiftLeft(2048)
        val expectedRr = r.multiply(r).mod(pub.modulus)
        val rrCheck = BigInteger(1, rrLe.reversedArray())
        assertEquals(expectedRr, rrCheck)
    }

    @Test
    fun sha1TokenSignatureVerifiesWithPublicKey() {
        val dir = tempFolder.newFolder("adb_sig")
        val ks = AdbKeyStore(dir)
        val kp = ks.getOrCreateKeyPair()
        val priv = kp.private as RSAPrivateKey
        val pub = kp.public as RSAPublicKey

        val token = ByteArray(20).also { SecureRandom().nextBytes(it) }
        val sig = AdbKeyStore.signSha1TokenPkcs1(priv, token)
        assertEquals(256, sig.size)

        // Verify textbook RSA: m = s^e mod n
        val s = BigInteger(1, sig)
        val m = s.modPow(pub.publicExponent, pub.modulus).toByteArray()
        val em = ByteArray(256)
        System.arraycopy(m, 0, em, 256 - m.size, m.size)

        assertEquals(0x00, em[0].toInt())
        assertEquals(0x01, em[1].toInt())
        // 218 bytes of 0xFF padding
        for (i in 2 until 220) {
            assertEquals(0xFF, em[i].toInt() and 0xFF)
        }
        assertEquals(0x00, em[220].toInt())
        val expectedPrefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )
        assertArrayEquals(expectedPrefix, em.copyOfRange(221, 236))
        assertArrayEquals(token, em.copyOfRange(236, 256))
        assertTrue(sig.isNotEmpty())
    }
}
