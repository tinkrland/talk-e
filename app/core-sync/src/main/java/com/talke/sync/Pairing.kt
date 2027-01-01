package com.talke.sync

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.security.MessageDigest
import java.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * pairing and frame encryption, matching `talke-core/src/crypto.rs`.
 *
 * x25519 comes from bouncycastle rather than the platform: `XDH` only exists from
 * api 33 and the app supports 28. chacha20-poly1305 is in the platform since 28.
 *
 * the short code is the first five bytes of sha-256 over the desktop's public
 * key, base32 encoded. a swapped key therefore shows a different code than the
 * one on the desktop screen.
 */
object Pairing {

    private const val NONCE_LEN = 12
    private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    class Identity(val privateKey: X25519PrivateKeyParameters) {
        val publicKey: ByteArray = privateKey.generatePublicKey().encoded

        fun session(peerPublic: ByteArray, ourId: String, peerId: String): ByteArray {
            val agreement = X25519Agreement()
            agreement.init(privateKey)
            val shared = ByteArray(agreement.agreementSize)
            agreement.calculateAgreement(X25519PublicKeyParameters(peerPublic, 0), shared, 0)
            return hkdf(shared, ourId, peerId)
        }
    }

    fun generateIdentity(): Identity =
        Identity(X25519PrivateKeyParameters(SecureRandom()))

    fun identityFromSeed(seed: ByteArray): Identity =
        Identity(X25519PrivateKeyParameters(seed, 0))

    fun seedOf(identity: Identity): ByteArray = identity.privateKey.encoded

    /** first five bytes of sha-256(public key), base32, eight characters. */
    fun shortCode(publicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
        return base32(digest.copyOfRange(0, 5))
    }

    /** "ABCD-EFGH" for reading off a screen. */
    fun displayShortCode(publicKey: ByteArray): String {
        val code = shortCode(publicKey)
        return "${code.substring(0, 4)}-${code.substring(4)}"
    }

    fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun unb64(text: String): ByteArray? =
        runCatching { Base64.getDecoder().decode(text.trim()) }.getOrNull()

    fun fingerprint(publicKey: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey)
        return digest.copyOfRange(0, 8).joinToString("") { "%02x".format(it) }
    }

    fun seal(key: ByteArray, plaintext: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_LEN)
        SecureRandom().nextBytes(nonce)
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        return nonce + cipher.doFinal(plaintext)
    }

    fun open(key: ByteArray, frame: ByteArray): ByteArray {
        require(frame.size > NONCE_LEN) { "frame is too short to hold a nonce" }
        val nonce = frame.copyOfRange(0, NONCE_LEN)
        val ciphertext = frame.copyOfRange(NONCE_LEN, frame.size)
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        return cipher.doFinal(ciphertext)
    }

    /** hkdf-sha256 with the two device ids as the salt, so order never matters. */
    private fun hkdf(shared: ByteArray, a: String, b: String): ByteArray {
        val (first, second) = if (a <= b) a to b else b to a
        val salt = "talke/$first/$second".toByteArray()
        val mac = Mac.getInstance("HmacSHA256")

        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(shared)

        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update("talke-sync-v1".toByteArray())
        mac.update(0x01)
        return mac.doFinal().copyOf(32)
    }

    private fun base32(bytes: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                out.append(BASE32[(buffer shr (bits - 5)) and 0x1F])
                bits -= 5
            }
        }
        if (bits > 0) {
            out.append(BASE32[(buffer shl (5 - bits)) and 0x1F])
        }
        return out.toString()
    }
}
