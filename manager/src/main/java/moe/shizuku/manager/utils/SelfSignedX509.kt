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

    fun generate(
        commonName: String,
        serialNumber: BigInteger,
        notBefore: Date,
        notAfter: Date,
        publicKey: PublicKey,
        privateKey: PrivateKey,
    ): X509Certificate {
        val der = encodeDer(commonName, serialNumber, notBefore, notAfter, publicKey, privateKey)
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    internal fun encodeDer(
        commonName: String,
        serialNumber: BigInteger,
        notBefore: Date,
        notAfter: Date,
        publicKey: PublicKey,
        privateKey: PrivateKey,
    ): ByteArray {
        val name = encodeCommonName(commonName)
        val validity = sequence(encodeTime(notBefore), encodeTime(notAfter))
        val tbsCertificate =
            sequence(
                VERSION_V3,
                integer(serialNumber),
                SHA256_WITH_RSA_ALG_ID,
                name,
                validity,
                name,
                publicKey.encoded, // Already a DER-encoded SubjectPublicKeyInfo
            )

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
        val cnUtf8 = tlv(0x0c, cn.toByteArray(Charsets.UTF_8))
        val attrTypeAndValue = sequence(OID_COMMON_NAME, cnUtf8)
        val rdn = tlv(0x31, attrTypeAndValue)
        return sequence(rdn)
    }

    private fun encodeTime(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc, Locale.ROOT).apply { time = date }
        val year = cal.get(Calendar.YEAR)
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = utc }
            tlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.ROOT).apply { timeZone = utc }
            tlv(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun integer(value: BigInteger): ByteArray = tlv(0x02, value.toByteArray())

    private fun bitString(bytes: ByteArray): ByteArray {
        val out = ByteArray(bytes.size + 1)
        out[0] = 0x00 // 0 unused bits
        System.arraycopy(bytes, 0, out, 1, bytes.size)
        return tlv(0x03, out)
    }

    private fun sequence(vararg elements: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (el in elements) body.write(el)
        return tlv(0x30, body.toByteArray())
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag)
        writeLength(out, content.size)
        out.write(content)
        return out.toByteArray()
    }

    private fun writeLength(out: ByteArrayOutputStream, length: Int) {
        if (length < 0x80) {
            out.write(length)
            return
        }
        val bytes = ByteArray(4)
        var n = 0
        var v = length
        while (v > 0) {
            bytes[n++] = (v and 0xff).toByte()
            v = v ushr 8
        }
        out.write(0x80 or n)
        for (i in n - 1 downTo 0) {
            out.write(bytes[i].toInt())
        }
    }
}
