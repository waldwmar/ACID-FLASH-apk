package cz.acidflash.app.core.usb

import android.content.Context
import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * RSA klíč hostitele pro ADB autentizaci.
 * Druhý telefon při prvním připojení zobrazí dialog „Povolit ladění USB?“
 * s otiskem tohoto klíče – uživatel ho musí na druhém telefonu potvrdit.
 * Žádné obcházení zámků: bez potvrzení na cílovém zařízení se nepřipojíme.
 */
class AdbKey private constructor(private val keyPair: KeyPair) {

    /** Podepíše AUTH token (RSA PKCS#1 v1.5, SHA-1 DigestInfo jako adbd). */
    fun signToken(token: ByteArray): ByteArray {
        // adbd očekává podpis SHA-1 hashe tokenu; token už je hash (20 B).
        val digestInfoPrefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.private)
        val block = ByteArray(256)
        // PKCS#1 v1.5: 0x00 0x01 FF…FF 0x00 DigestInfo||hash
        block[0] = 0
        block[1] = 1
        val payload = digestInfoPrefix + token
        val paddingLength = block.size - payload.size - 3
        for (i in 0 until paddingLength) block[2 + i] = 0xFF.toByte()
        block[2 + paddingLength] = 0
        payload.copyInto(block, 3 + paddingLength)
        return cipher.doFinal(block)
    }

    /**
     * Veřejný klíč ve formátu adbd (RSAPublicKey struct, base64 + komentář):
     * len, n0inv, modulus (little-endian), rr, exponent.
     */
    fun publicKeyBlob(comment: String = "acid-flash@telefon"): ByteArray {
        val publicKey = keyPair.public as RSAPublicKey
        val modulus = publicKey.modulus
        val exponent = publicKey.publicExponent.toInt()
        val words = 64 // 2048 bitů
        val modulusWords = toLittleEndianWords(modulus, words)
        val n0inv = computeN0Inv(modulusWords[0])
        val rr = computeRr(modulus, words)
        val rrWords = toLittleEndianWords(rr, words)

        val out = java.io.ByteArrayOutputStream()
        fun writeInt(value: Int) {
            out.write(value and 0xFF)
            out.write((value shr 8) and 0xFF)
            out.write((value shr 16) and 0xFF)
            out.write((value shr 24) and 0xFF)
        }
        writeInt(words)
        writeInt(n0inv)
        modulusWords.forEach { writeInt(it) }
        rrWords.forEach { writeInt(it) }
        writeInt(exponent)
        val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        return "$base64 $comment\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun toLittleEndianWords(value: BigInteger, words: Int): IntArray {
        val result = IntArray(words)
        var remaining = value
        val mask = BigInteger.valueOf(0xFFFFFFFFL)
        for (i in 0 until words) {
            result[i] = remaining.and(mask).toInt()
            remaining = remaining.shiftRight(32)
        }
        return result
    }

    private fun computeN0Inv(n0: Int): Int {
        // -1/n0 mod 2^32 (Newtonova iterace)
        var inv = 1
        repeat(5) { inv = inv * (2 - n0 * inv) }
        return -inv
    }

    private fun computeRr(modulus: BigInteger, words: Int): BigInteger {
        val r = BigInteger.ONE.shiftLeft(words * 32)
        return r.multiply(r).mod(modulus)
    }

    companion object {
        /** Načte uložený klíč, nebo vygeneruje nový (uloží se do vnitřní paměti). */
        fun loadOrCreate(context: Context): AdbKey {
            val dir = File(context.filesDir, "adb").apply { mkdirs() }
            val privateFile = File(dir, "adbkey.pkcs8")
            val publicFile = File(dir, "adbkey.pub.x509")
            if (privateFile.exists() && publicFile.exists()) {
                runCatching {
                    val factory = KeyFactory.getInstance("RSA")
                    val privateKey = factory.generatePrivate(
                        PKCS8EncodedKeySpec(privateFile.readBytes())
                    ) as RSAPrivateKey
                    val publicKey = factory.generatePublic(
                        X509EncodedKeySpec(publicFile.readBytes())
                    ) as RSAPublicKey
                    return AdbKey(KeyPair(publicKey, privateKey))
                }
            }
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(2048)
            val keyPair = generator.generateKeyPair()
            privateFile.writeBytes(keyPair.private.encoded)
            publicFile.writeBytes(keyPair.public.encoded)
            return AdbKey(keyPair)
        }
    }
}
