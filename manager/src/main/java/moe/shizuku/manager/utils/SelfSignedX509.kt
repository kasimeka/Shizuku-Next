package moe.shizuku.manager.utils

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Minimal pure-JDK DER encoder for self-signed X.509 v3 RSA certificates (RFC 5280).
 *
 * Replaces `org.bouncycastle:bcpkix-jdk18on` (7,234 classes / 10 MB) whose only callers in this app were `AdbKey` and
 * `ApkSigner`, both of which only need a self-signed `CN=...` certificate signed with `SHA256withRSA`.
 */
object SelfSignedX509 {

    // AlgorithmIdentifier ::= SEQUENCE { sha256WithRSAEncryption (1.2.840.113549.1.1.11), NULL }
    private val SHA256_WITH_RSA_ALG_ID =
        byteArrayOf(
            0x30,
            0x0d,
            0x06,
            0x09,
            0x2a,
            0x86.toByte(),
            0x48,
            0x86.toByte(),
            0xf7.toByte(),
            0x0d,
            0x01,
            0x01,
            0x0b,
            0x05,
            0x00,
        )

    // OID 2.5.4.3 (id-at-commonName)
    private val OID_COMMON_NAME = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)

    // [0] EXPLICIT INTEGER 2 (X.509 v3)
    private val VERSION_V3 = byteArrayOf(0xa0.toByte(), 0x03, 0x02, 0x01, 0x02)

    private const val TAG_INTEGER = 0x02
    private const val TAG_BIT_STRING = 0x03
    private const val TAG_UTF8_STRING = 0x0c
    private const val TAG_UTC_TIME = 0x17
    private const val TAG_GENERALIZED_TIME = 0x18
    private const val TAG_SEQUENCE = 0x30
    private const val TAG_SET = 0x31

    /** The years RFC 5280 says are written as UTCTime; the rest are GeneralizedTime. */
    private val UTC_TIME_YEARS = 1950..2049

    /** A length at or above this takes the long form: a byte count, then the bytes. */
    private const val LONG_FORM_LENGTH = 0x80
    private const val BYTE_MASK = 0xff

    /** Tag, the long form's count byte, and an Int's bytes at most. */
    private const val TLV_OVERHEAD = 2 + Int.SIZE_BYTES

    // These are the certificate's own fields, each named at the call site.
    @Suppress("LongParameterList")
    fun generate(
        commonName: String,
        serialNumber: BigInteger,
        notBefore: Date,
        notAfter: Date,
        publicKey: PublicKey,
        privateKey: PrivateKey,
    ): X509Certificate {
        val der = encodeDer(tbsCertificate(commonName, serialNumber, notBefore, notAfter, publicKey), privateKey)
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun tbsCertificate(
        commonName: String,
        serialNumber: BigInteger,
        notBefore: Date,
        notAfter: Date,
        publicKey: PublicKey,
    ): ByteArray {
        val name = encodeCommonName(commonName)
        val validity = sequence(encodeTime(notBefore), encodeTime(notAfter))
        return sequence(
            VERSION_V3,
            integer(serialNumber),
            SHA256_WITH_RSA_ALG_ID,
            name,
            validity,
            name,
            publicKey.encoded, // Already a DER-encoded SubjectPublicKeyInfo
        )
    }

    private fun encodeDer(tbsCertificate: ByteArray, privateKey: PrivateKey): ByteArray {
        val signatureBytes =
            Signature.getInstance("SHA256withRSA").run {
                initSign(privateKey)
                update(tbsCertificate)
                sign()
            }

        return sequence(
            tbsCertificate,
            SHA256_WITH_RSA_ALG_ID,
            bitString(signatureBytes),
        )
    }

    private fun encodeCommonName(cn: String): ByteArray {
        val cnUtf8 = tlv(TAG_UTF8_STRING, cn.toByteArray(Charsets.UTF_8))
        val attrTypeAndValue = sequence(OID_COMMON_NAME, cnUtf8)
        val rdn = tlv(TAG_SET, attrTypeAndValue)
        return sequence(rdn)
    }

    private fun encodeTime(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc, Locale.ROOT).apply { time = date }
        val year = cal.get(Calendar.YEAR)
        val (tag, pattern) =
            if (year in UTC_TIME_YEARS) TAG_UTC_TIME to "yyMMddHHmmss'Z'"
            else TAG_GENERALIZED_TIME to "yyyyMMddHHmmss'Z'"
        val fmt = SimpleDateFormat(pattern, Locale.ROOT).apply { timeZone = utc }
        return tlv(tag, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun integer(value: BigInteger): ByteArray = tlv(TAG_INTEGER, value.toByteArray())

    private fun bitString(bytes: ByteArray): ByteArray {
        val out = ByteArray(bytes.size + 1)
        out[0] = 0x00 // 0 unused bits
        System.arraycopy(bytes, 0, out, 1, bytes.size)
        return tlv(TAG_BIT_STRING, out)
    }

    private fun sequence(vararg elements: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (el in elements) body.write(el)
        return tlv(TAG_SEQUENCE, body.toByteArray())
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + TLV_OVERHEAD)
        out.write(tag)
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, length: Int) {
        if (length < LONG_FORM_LENGTH) {
            out.write(length)
            return
        }
        val bytes =
            generateSequence(length) { it ushr Byte.SIZE_BITS }
                .takeWhile { it > 0 }
                .map { it and BYTE_MASK }
                .toList()
                .asReversed()
        out.write(LONG_FORM_LENGTH or bytes.size)
        bytes.forEach(out::write)
    }
}
