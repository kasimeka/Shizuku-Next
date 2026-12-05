package moe.shizuku.manager.manage

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The password wrapping of a [WifiBackup] file: the format byte, a salt, an initialisation vector and the ciphertext.
 *
 * Nothing is derived from the device and no key is stored, so losing the password loses the file.
 */
object WifiBackupCipher {

    /** The size of each part of the encrypted container, in bytes. */
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    /** What the key is stretched to. Their numbers: a file has to stay readable by both apps. */
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128

    /**
     * The smallest thing that can be a container: its header, plus the tag a body cannot be shorter than. Used to tell
     * a container from a file that merely starts with the same byte.
     */
    internal const val MIN_CONTAINER_BYTES = 1 + SALT_BYTES + IV_BYTES + TAG_BITS / 8

    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val ALGORITHM = "AES"

    /**
     * The container: the format byte, a fresh salt, a fresh initialisation vector, then the ciphertext. The random
     * parts are per file rather than per password, so exporting twice with the same password does not produce the same
     * file.
     */
    internal fun encrypt(content: ByteArray, password: String, format: WifiBackup.Format): ByteArray {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(TAG_BITS, iv))

        return byteArrayOf(format.ordinal.toByte()) + salt + iv + cipher.doFinal(content)
    }

    /** What the container held, or null when the password does not open it. */
    internal fun decrypt(container: ByteArray, password: String): ByteArray? =
        runCatching {
                val salt = container.copyOfRange(1, 1 + SALT_BYTES)
                val iv = container.copyOfRange(1 + SALT_BYTES, 1 + SALT_BYTES + IV_BYTES)
                val body = container.copyOfRange(1 + SALT_BYTES + IV_BYTES, container.size)

                // The format byte says what the plaintext is, and the ciphertext authenticates itself: a
                // wrong password fails here rather than coming back as noise for a parser to choke on.
                val format = WifiBackup.Format.entries[container[0].toInt()]
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(TAG_BITS, iv))
                format to cipher.doFinal(body)
            }
            .getOrNull()
            ?.second

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val stretched = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded

        return SecretKeySpec(stretched, ALGORITHM)
    }
}
