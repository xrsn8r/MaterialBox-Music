package app.materialbox.music.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private val random = SecureRandom()
private val encoder = Base64.getUrlEncoder().withoutPadding()
private val decoder = Base64.getUrlDecoder()
private const val NONCE = 12

private fun hmac(key: ByteArray, text: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(text) }

private fun encrypt(key: ByteArray, plain: ByteArray, about: String): String {
    val nonce = ByteArray(NONCE).also(random::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD(about.toByteArray()) }
    return encoder.encodeToString(nonce + cipher.doFinal(plain))
}

/** Throws when [key] isn't the right one, or when anything was changed. */
private fun decrypt(key: ByteArray, sealed: String, about: String): ByteArray {
    val all = decoder.decode(sealed)
    require(all.size > NONCE)
    return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, all, 0, NONCE)); updateAAD(about.toByteArray()); doFinal(all, NONCE, all.size - NONCE) }
}

/**
 * Locks everything that is synced, so the server and its backups only hold scrambled text. It's made on
 * the first device, written as 24 letters and digits, and never sent anywhere in the open.
 */
class SyncKey private constructor(private val letters: String) {
    private val sealing = hmac(letters.toByteArray(), "seal".toByteArray())
    private val naming = hmac(letters.toByteArray(), "name".toByteArray())

    /** The name the server knows an entry by. It says nothing about the song, but is the same on every device. */
    fun name(kind: String, key: String): String = encoder.encodeToString(hmac(naming, "$kind\n$key".toByteArray()).copyOf(18))

    fun seal(text: String, about: String): String =
        encrypt(sealing, ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray(), about)

    /** Null when it was sealed with another key. */
    fun open(sealed: String, about: String): String? = runCatching { InflaterInputStream(ByteArrayInputStream(decrypt(sealing, sealed, about))).use { it.readBytes() }.decodeToString() }.getOrNull()

    /** To write down, in groups of four. */
    override fun toString() = letters.chunked(4).joinToString("-")
    override fun equals(other: Any?) = other is SyncKey && other.letters == letters
    override fun hashCode() = letters.hashCode()

    companion object {
        /** No 0/O, 1/I/L. */
        private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        const val LENGTH = 24
        fun new() = SyncKey((1..LENGTH).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString(""))
        /** Typed with or without dashes and in any case. Null when it can't be a key. */
        fun parse(text: String): SyncKey? = text.uppercase().filter { it.isLetterOrDigit() }.takeIf { t -> t.length == LENGTH && t.all { it in ALPHABET } }?.let(::SyncKey)
    }
}

/**
 * Hands the key to a new device while it's being approved. The waiting device shows its public half to
 * the approving one through the server, which can't open what comes back.
 */
class Handover {
    private val mine: KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    val publicKey: String get() = encoder.encodeToString(mine.public.encoded)

    fun open(box: String): SyncKey? = runCatching {
        val (theirs, sealed) = box.split('.')
        SyncKey.parse(decrypt(shared(mine, publicKey(theirs)), sealed, ABOUT).decodeToString())
    }.getOrNull()

    companion object {
        private const val ABOUT = "sync key"
        private fun publicKey(text: String): PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoder.decode(text)))
        private fun shared(mine: KeyPair, theirs: PublicKey) = hmac(ABOUT.toByteArray(), KeyAgreement.getInstance("ECDH").run { init(mine.private); doPhase(theirs, true); generateSecret() })

        /** Null when [publicKey] isn't one, so the new device has to be given the key by hand. */
        fun seal(key: SyncKey, publicKey: String): String? = runCatching {
            val once = Handover()
            once.publicKey + "." + encrypt(shared(once.mine, publicKey(publicKey)), key.toString().toByteArray(), ABOUT)
        }.getOrNull()
    }
}
