package moe.shizuku.manager.adb

import android.annotation.SuppressLint
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.Key
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ktx.isUserUnlockedCompat
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.utils.SelfSignedX509
import rikka.core.ktx.unsafeLazy

private const val TAG = "AdbKey"

class AdbKey(private val adbKeyStore: AdbKeyStore, name: String) {

    companion object {

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ENCRYPTION_KEY_ALIAS = "_adbkey_encryption_key_"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        /** Which side made the AES key that wraps the ADB private key. */
        private const val MODE_KEYSTORE = "keystore"
        private const val MODE_SOFTWARE = "software"
        private const val PREF_ENCRYPTION_MODE = "adbkey_encryption_mode"
        private const val PREF_SOFTWARE_KEY = "adbkey_software_key"

        private const val IV_SIZE_IN_BYTES = 12
        private const val TAG_SIZE_IN_BYTES = 16
        private const val AAD_SIZE_IN_BYTES = 16

        private const val AES_KEY_BITS = 256

        /**
         * How many times the keystore is asked for its key. A KeyMint under load reports transient failures as the same
         * exception, and a phone that answers this way three times is one to fall back on rather than to keep the user
         * waiting on.
         */
        private const val KEYSTORE_ATTEMPTS = 3
        private const val KEYSTORE_RETRY_DELAY_MS = 100L

        /** 2048-01-01, the end of the certificate's validity. */
        private const val CERTIFICATE_NOT_AFTER_MS = 2_461_449_600_000L

        private const val SHA1_SIZE_IN_BYTES = 20

        /**
         * The PKCS#1 v1.5 padding and SHA-1 DigestInfo that come before adbd's 20-byte token in the block it is signed
         * as.
         */
        private val PADDING: ByteArray = run {
            val blockType = byteArrayOf(0x00, 0x01)
            val separator = byteArrayOf(0x00)
            val digestInfo =
                byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)
            val fill =
                ANDROID_PUBKEY_MODULUS_SIZE - SHA1_SIZE_IN_BYTES - digestInfo.size - blockType.size - separator.size
            blockType + ByteArray(fill) { 0xFF.toByte() } + separator + digestInfo
        }
    }

    private val encryptionKey: Key = getOrCreateEncryptionKey()

    private val privateKey: RSAPrivateKey = getOrCreatePrivateKey()
    private val publicKey: RSAPublicKey =
        KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(privateKey.modulus, RSAKeyGenParameterSpec.F4))
            as RSAPublicKey

    private val certificate: X509Certificate =
        SelfSignedX509.generate(
            commonName = "00",
            serialNumber = BigInteger.ONE,
            notBefore = Date(0),
            notAfter = Date(CERTIFICATE_NOT_AFTER_MS),
            publicKey = publicKey,
            privateKey = privateKey,
        )

    val adbPublicKey: ByteArray by unsafeLazy { publicKey.adbEncoded(name) }

    /**
     * The key that encrypts the stored ADB private key.
     *
     * The Android Keystore is the one this app wants: the key never leaves the TEE, and a copy of the preferences
     * cannot take it to another device. Some devices cannot create that key at all - a OnePlus Nord CE 5G on Android 13
     * answers with `ProviderException: Keystore key generation failed` - and refusing to start there leaves Shizuku
     * permanently broken over a KeyMint that will not make an AES key. So the failure is answered with a software key
     * kept in this app's preferences, and the choice is written down so every later run uses the same one: a run that
     * went back to the keystore would find the ADB key stored under the software key unreadable and replace it, losing
     * the pairing.
     */
    private fun getOrCreateEncryptionKey(): Key {
        if (adbKeyStore.getString(PREF_ENCRYPTION_MODE) == MODE_SOFTWARE) {
            return softwareEncryptionKey()
        }

        val fromKeyStore =
            runCatching { getOrCreateKeyStoreKey() }
                .onFailure {
                    Diag.warn(TAG, "AndroidKeyStore cannot make the ADB key encryption key", it)
                }
                .getOrNull()
        if (fromKeyStore != null) {
            adbKeyStore.putString(PREF_ENCRYPTION_MODE, MODE_KEYSTORE)
            return fromKeyStore
        }

        // Written before the key is made: a process killed in between would otherwise come back
        // to the keystore and generate a new ADB key over the one it left here.
        adbKeyStore.putString(PREF_ENCRYPTION_MODE, MODE_SOFTWARE)
        return softwareEncryptionKey()
    }

    /** The keystore key, made when there is none. */
    private fun getOrCreateKeyStoreKey(): Key {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
        keyStore.load(null)
        return keyStore.getKey(ENCRYPTION_KEY_ALIAS, null) ?: generateKeyStoreKey(keyStore, KEYSTORE_ATTEMPTS)
    }

    private tailrec fun generateKeyStoreKey(keyStore: KeyStore, attemptsLeft: Int): Key {
        val generated = runCatching { newKeyStoreKey() }
        val failure = generated.exceptionOrNull() ?: return generated.getOrThrow()
        // An alias that exists but cannot be read looks the same as one that is not there from
        // the keystore's answer, and generation then fails because the name is taken. Removing it
        // is safe: a key that could not be read is not one this run can use, and the ciphertext it
        // would have opened is unreadable either way.
        runCatching { keyStore.deleteEntry(ENCRYPTION_KEY_ALIAS) }
        if (attemptsLeft <= 1) throw failure
        Thread.sleep(KEYSTORE_RETRY_DELAY_MS)
        return generateKeyStoreKey(keyStore, attemptsLeft - 1)
    }

    private fun newKeyStoreKey(): Key {
        val parameterSpec =
            KeyGenParameterSpec.Builder(
                    ENCRYPTION_KEY_ALIAS,
                    KeyProperties.PURPOSE_DECRYPT or KeyProperties.PURPOSE_ENCRYPT,
                )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(AES_KEY_BITS)
        // Naming the ordinary TEE rather than leaving it to a device that may report a StrongBox
        // it cannot reach and fail the generation for that reason.
        parameterSpec.setIsStrongBoxBacked(false)
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        keyGenerator.init(parameterSpec.build())
        return keyGenerator.generateKey()
    }

    /**
     * A key this app can always make.
     *
     * It is not hardware-backed and it sits beside the ciphertext, so it is not the protection the keystore is. It is
     * what keeps a phone whose keystore cannot make an AES key able to start Shizuku at all: the ADB private key is
     * still not stored as plain text, and both halves stay inside this app's sandbox.
     */
    private fun softwareEncryptionKey(): Key {
        adbKeyStore.getString(PREF_SOFTWARE_KEY)?.let { stored ->
            return SecretKeySpec(Base64.decode(stored, Base64.NO_WRAP), "AES")
        }

        val bytes = ByteArray(AES_KEY_BITS / Byte.SIZE_BITS)
        SecureRandom().nextBytes(bytes)
        adbKeyStore.putString(PREF_SOFTWARE_KEY, String(Base64.encode(bytes, Base64.NO_WRAP)))
        return SecretKeySpec(bytes, "AES")
    }

    private fun encrypt(plaintext: ByteArray, aad: ByteArray?): ByteArray? {
        if (plaintext.size > Int.MAX_VALUE - IV_SIZE_IN_BYTES - TAG_SIZE_IN_BYTES) {
            return null
        }
        val ciphertext = ByteArray(IV_SIZE_IN_BYTES + plaintext.size + TAG_SIZE_IN_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey)
        cipher.updateAAD(aad)
        cipher.doFinal(plaintext, 0, plaintext.size, ciphertext, IV_SIZE_IN_BYTES)
        System.arraycopy(cipher.iv, 0, ciphertext, 0, IV_SIZE_IN_BYTES)
        return ciphertext
    }

    private fun decrypt(ciphertext: ByteArray, aad: ByteArray?): ByteArray? {
        if (ciphertext.size < IV_SIZE_IN_BYTES + TAG_SIZE_IN_BYTES) {
            return null
        }
        val params = GCMParameterSpec(Byte.SIZE_BITS * TAG_SIZE_IN_BYTES, ciphertext, 0, IV_SIZE_IN_BYTES)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey, params)
        cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext, IV_SIZE_IN_BYTES, ciphertext.size - IV_SIZE_IN_BYTES)
    }

    private fun getOrCreatePrivateKey(): RSAPrivateKey {
        val aad = ByteArray(AAD_SIZE_IN_BYTES)
        "adbkey".toByteArray().copyInto(aad)
        return adbKeyStore.get()?.let { readPrivateKey(it, aad) } ?: createPrivateKey(aad)
    }

    /**
     * The stored key, or null when it cannot be decrypted and a new one has to take its place.
     *
     * Any exception counts: the keystore behind the cipher fails with vendor-specific runtime exceptions as well as
     * security ones, and each of them means the same here.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun readPrivateKey(ciphertext: ByteArray, aad: ByteArray): RSAPrivateKey? =
        try {
            val plaintext = decrypt(ciphertext, aad)
            KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(plaintext)) as RSAPrivateKey
        } catch (e: Exception) {
            // A key that cannot be read is not a key that does not exist, and before the first
            // unlock the keystore may well not be able to read it yet. Generating a new one here
            // would be saved over the good one, and the device that trusted it would no longer
            // know this app: a pairing nobody asked to lose. So while the user is locked the
            // failure is the answer, and the start reports it; the start made at the unlock
            // reads the key properly. Unlocked, a key that cannot be decrypted really is gone
            // (a restored backup, a reset keystore) and a new one is the only way forward.
            if (!ShizukuApplication.appContext.isUserUnlockedCompat()) {
                throw IllegalStateException("The ADB key could not be read while the user is locked", e)
            }
            null
        }

    private fun createPrivateKey(aad: ByteArray): RSAPrivateKey {
        val keyPairGenerator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA)
        keyPairGenerator.initialize(RSAKeyGenParameterSpec(RSA_KEY_BITS, RSAKeyGenParameterSpec.F4))
        val privateKey = keyPairGenerator.generateKeyPair().private as RSAPrivateKey
        encrypt(privateKey.encoded, aad)?.let(adbKeyStore::put)
        return privateKey
    }

    fun sign(data: ByteArray?): ByteArray {
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        cipher.update(PADDING)
        return cipher.doFinal(data)
    }

    private val keyManager
        get() =
            object : X509ExtendedKeyManager() {
                private val alias = "key"

                override fun chooseClientAlias(
                    keyTypes: Array<out String>,
                    issuers: Array<out Principal>?,
                    socket: Socket?,
                ): String? {
                    if (BuildConfig.DEBUG) {
                        Log.d(
                            TAG,
                            "chooseClientAlias: keyType=${keyTypes.contentToString()}, issuers=${issuers?.contentToString()}",
                        )
                    }
                    return if ("RSA" in keyTypes) alias else null
                }

                override fun getCertificateChain(alias: String?): Array<X509Certificate>? {
                    if (BuildConfig.DEBUG) Log.d(TAG, "getCertificateChain: alias=$alias")
                    return if (alias == this.alias) arrayOf(certificate) else null
                }

                override fun getPrivateKey(alias: String?): PrivateKey? {
                    if (BuildConfig.DEBUG) Log.d(TAG, "getPrivateKey: alias=$alias")
                    return if (alias == this.alias) privateKey else null
                }

                override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

                override fun getServerAliases(keyType: String, issuers: Array<out Principal>?): Array<String>? = null

                override fun chooseServerAlias(
                    keyType: String,
                    issuers: Array<out Principal>?,
                    socket: Socket?,
                ): String? = null
            }

    /**
     * Accepts every certificate. adbd presents a self-signed one, and what makes the connection trusted is the other
     * direction: adbd only accepts a client whose key it was paired with. adb's own client does the same.
     */
    private val trustManager
        get() =
            @SuppressLint("CustomX509TrustManager")
            object : X509ExtendedTrustManager() {

                @SuppressLint("TrustAllX509TrustManager")
                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    socket: Socket?,
                ) {
                    // Trusted: see trustManager.
                }

                @SuppressLint("TrustAllX509TrustManager")
                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    engine: SSLEngine?,
                ) {
                    // Trusted: see trustManager.
                }

                @SuppressLint("TrustAllX509TrustManager")
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    // Trusted: see trustManager.
                }

                @SuppressLint("TrustAllX509TrustManager")
                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    socket: Socket?,
                ) {
                    // Trusted: see trustManager.
                }

                @SuppressLint("TrustAllX509TrustManager")
                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?,
                    authType: String?,
                    engine: SSLEngine?,
                ) {
                    // Trusted: see trustManager.
                }

                @SuppressLint("TrustAllX509TrustManager")
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                    // Trusted: see trustManager.
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }

    val sslContext: SSLContext by unsafeLazy {
        val sslContext = SSLContext.getInstance("TLSv1.3")
        sslContext.init(arrayOf(keyManager), arrayOf(trustManager), SecureRandom())
        sslContext
    }
}

interface AdbKeyStore {

    fun put(bytes: ByteArray)

    fun get(): ByteArray?

    /** A value kept with the key, for the encryption mode and the software key itself. */
    fun getString(key: String): String?

    fun putString(key: String, value: String)
}

class PreferenceAdbKeyStore(private val preference: SharedPreferences) : AdbKeyStore {

    private val preferenceKey = "adbkey"

    override fun put(bytes: ByteArray) {
        preference.edit { putString(preferenceKey, String(Base64.encode(bytes, Base64.NO_WRAP))) }
    }

    override fun get(): ByteArray? =
        preference.getString(preferenceKey, null)?.let { Base64.decode(it, Base64.NO_WRAP) }

    override fun getString(key: String): String? = preference.getString(key, null)

    override fun putString(key: String, value: String) {
        preference.edit { putString(key, value) }
    }
}

private const val RSA_KEY_BITS = 2048
private const val ANDROID_PUBKEY_MODULUS_SIZE = RSA_KEY_BITS / Byte.SIZE_BITS
private const val ANDROID_PUBKEY_MODULUS_SIZE_WORDS = ANDROID_PUBKEY_MODULUS_SIZE / Int.SIZE_BYTES

/** The size of the RSAPublicKey struct below: three words and two moduli. */
private const val RSA_PUBLIC_KEY_SIZE = 3 * Int.SIZE_BYTES + 2 * ANDROID_PUBKEY_MODULUS_SIZE

private val WORD_MODULUS: BigInteger = BigInteger.ONE.shiftLeft(Int.SIZE_BITS)

/** Little-endian 32-bit words, padded with zeros at the end. */
private fun BigInteger.toAdbEncoded(): IntArray =
    IntArray(ANDROID_PUBKEY_MODULUS_SIZE_WORDS) { shiftRight(Int.SIZE_BITS * it).toInt() }

internal fun RSAPublicKey.adbEncoded(name: String): ByteArray {
    // https://cs.android.com/android/platform/superproject/+/android-10.0.0_r30:system/core/libcrypto_utils/android_pubkey.c

    /*
    typedef struct RSAPublicKey {
        uint32_t modulus_size_words; // ANDROID_PUBKEY_MODULUS_SIZE
        uint32_t n0inv; // n0inv = -1 / N[0] mod 2^32
        uint8_t modulus[ANDROID_PUBKEY_MODULUS_SIZE];
        uint8_t rr[ANDROID_PUBKEY_MODULUS_SIZE]; // rr = (2^(rsa_size)) ^ 2 mod N
        uint32_t exponent;
    } RSAPublicKey;
    */

    val n0inv = modulus.remainder(WORD_MODULUS).modInverse(WORD_MODULUS).negate()
    val r = BigInteger.ONE.shiftLeft(RSA_KEY_BITS)
    val rr = r.modPow(BigInteger.valueOf(2), modulus)

    val buffer = ByteBuffer.allocate(RSA_PUBLIC_KEY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
    buffer.putInt(ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
    buffer.putInt(n0inv.toInt())
    modulus.toAdbEncoded().forEach { buffer.putInt(it) }
    rr.toAdbEncoded().forEach { buffer.putInt(it) }
    buffer.putInt(publicExponent.toInt())

    return Base64.encode(buffer.array(), Base64.NO_WRAP) + " $name\u0000".toByteArray()
}
