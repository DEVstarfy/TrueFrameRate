package com.shield.afr.adb

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Creates, stores and signs with an RSA-2048 key that adbd accepts (Android mincrypt),
 * using only standard Java and Android APIs (no BouncyCastle or desktop classes).
 */
class AdbKeyStore(private val storageDir: File) {
    private val privateFile = File(storageDir, "adbkey.pk8")
    private val publicDerFile = File(storageDir, "adbkey.pub.der")
    private val publicAdbFile = File(storageDir, "adbkey.pub")

    @Volatile
    private var cachedKeyPair: KeyPair? = null

    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        synchronized(this) {
            cachedKeyPair?.let { return it }
            if (!storageDir.exists()) {
                storageDir.mkdirs()
            }
            val loaded = loadExistingKeyPair()
            if (loaded != null) {
                cachedKeyPair = loaded
                return loaded
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(KEY_SIZE_BITS)
            val generated = generator.generateKeyPair()
            privateFile.writeBytes(generated.private.encoded)
            publicDerFile.writeBytes(generated.public.encoded)
            val adbPubText = formatAdbPublicKeyString(generated.public as RSAPublicKey, KEY_NAME)
            publicAdbFile.writeText(adbPubText, Charsets.UTF_8)
            cachedKeyPair = generated
            return generated
        }
    }

    fun getAdbPublicKeyPayload(): ByteArray {
        val kp = getOrCreateKeyPair()
        val text = formatAdbPublicKeyString(kp.public as RSAPublicKey, KEY_NAME)
        return (text + "\u0000").toByteArray(Charsets.UTF_8)
    }

    fun signToken(token: ByteArray): ByteArray {
        val kp = getOrCreateKeyPair()
        return signSha1TokenPkcs1(kp.private as RSAPrivateKey, token)
    }

    private fun loadExistingKeyPair(): KeyPair? {
        if (!privateFile.exists() || !publicDerFile.exists()) return null
        return try {
            val kf = KeyFactory.getInstance("RSA")
            val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privateFile.readBytes()))
            val pub = kf.generatePublic(X509EncodedKeySpec(publicDerFile.readBytes()))
            KeyPair(pub, priv)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val KEY_SIZE_BITS = 2048
        const val KEY_BYTES = KEY_SIZE_BITS / 8 // 256
        const val KEY_WORDS = KEY_SIZE_BITS / 32 // 64
        const val KEY_NAME = "shield-afr@localhost"

        // ASN.1 DER DigestInfo prefix for SHA-1 (RFC 3447)
        private val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )

        /**
         * PKCS#1 v1.5 signature over the raw 20-byte SHA-1 token sent by adbd.
         * Uses BigInteger.modPow to avoid differences between JCA and Conscrypt providers.
         */
        fun signSha1TokenPkcs1(privateKey: RSAPrivateKey, token: ByteArray): ByteArray {
            require(token.size == 20) { "The ADB token must be 20 bytes (got ${token.size})" }
            val modulusBytes = (privateKey.modulus.bitLength() + 7) / 8
            val tLen = SHA1_DIGEST_INFO_PREFIX.size + token.size
            val psLen = modulusBytes - 3 - tLen
            require(psLen >= 8) { "RSA modulus too small" }

            val em = ByteArray(modulusBytes)
            em[0] = 0x00
            em[1] = 0x01
            for (i in 2 until 2 + psLen) {
                em[i] = 0xFF.toByte()
            }
            em[2 + psLen] = 0x00
            System.arraycopy(SHA1_DIGEST_INFO_PREFIX, 0, em, 3 + psLen, SHA1_DIGEST_INFO_PREFIX.size)
            System.arraycopy(token, 0, em, 3 + psLen + SHA1_DIGEST_INFO_PREFIX.size, token.size)

            val m = BigInteger(1, em)
            val s = m.modPow(privateKey.privateExponent, privateKey.modulus)
            return toFixedLengthBigEndian(s, modulusBytes)
        }

        /**
         * Writes an RSAPublicKey in the mincrypt binary format (524-byte RSAPublicKey struct),
         * Base64-encoded and followed by the host name.
         */
        fun encodeMincryptPublicKey(publicKey: RSAPublicKey): ByteArray {
            val n = publicKey.modulus
            val e = publicKey.publicExponent
            val r32 = BigInteger.ONE.shiftLeft(32)
            val r = BigInteger.ONE.shiftLeft(KEY_SIZE_BITS)
            val rr = r.multiply(r).mod(n)
            val n0Inv = n.mod(r32).modInverse(r32).negate().mod(r32)

            val out = ByteBuffer.allocate(4 + 4 + KEY_BYTES + KEY_BYTES + 4)
                .order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(KEY_WORDS)
            out.putInt(n0Inv.toInt())
            out.put(toFixedLengthLittleEndian(n, KEY_BYTES))
            out.put(toFixedLengthLittleEndian(rr, KEY_BYTES))
            out.putInt(e.toInt())
            return out.array()
        }

        fun formatAdbPublicKeyString(publicKey: RSAPublicKey, keyName: String = KEY_NAME): String {
            val encoded = Base64.getEncoder().encodeToString(encodeMincryptPublicKey(publicKey))
            return "$encoded $keyName"
        }

        private fun toFixedLengthBigEndian(value: BigInteger, length: Int): ByteArray {
            val raw = value.toByteArray()
            val out = ByteArray(length)
            if (raw.size >= length) {
                System.arraycopy(raw, raw.size - length, out, 0, length)
            } else {
                System.arraycopy(raw, 0, out, length - raw.size, raw.size)
            }
            return out
        }

        private fun toFixedLengthLittleEndian(value: BigInteger, length: Int): ByteArray {
            val be = toFixedLengthBigEndian(value, length)
            be.reverse()
            return be
        }
    }
}
