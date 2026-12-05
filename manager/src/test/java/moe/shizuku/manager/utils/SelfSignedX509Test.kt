package moe.shizuku.manager.utils

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Test

class SelfSignedX509Test {

    @Test
    fun generatesValidV3CertForAdbKeyDates() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val notBefore = Date(0L)
        val notAfter = Date(2461449600L * 1000L) // 2048-01-01T00:00:00Z (UTCTime)

        val cert =
            SelfSignedX509.generate(
                commonName = "00",
                serialNumber = BigInteger.ONE,
                notBefore = notBefore,
                notAfter = notAfter,
                publicKey = kp.public,
                privateKey = kp.private,
            )

        cert.verify(kp.public)
        assertEquals(3, cert.version)
        assertEquals(BigInteger.ONE, cert.serialNumber)
        assertEquals("CN=00", cert.subjectX500Principal.name)
        assertEquals("CN=00", cert.issuerX500Principal.name)
        assertEquals(notBefore.time, cert.notBefore.time)
        assertEquals(notAfter.time, cert.notAfter.time)
        assertEquals(kp.public, cert.publicKey)
    }

    @Test
    fun generatesValidV3CertWithGeneralizedTimeAfter2049() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val notBefore = Date(1700000000000L)
        val notAfter = Date(2600000000000L) // 2052 (GeneralizedTime)

        val cert =
            SelfSignedX509.generate(
                commonName = "Shizuku",
                serialNumber = BigInteger.valueOf(123456789L),
                notBefore = notBefore,
                notAfter = notAfter,
                publicKey = kp.public,
                privateKey = kp.private,
            )

        cert.verify(kp.public)
        assertEquals(3, cert.version)
        assertEquals(BigInteger.valueOf(123456789L), cert.serialNumber)
        assertEquals("CN=Shizuku", cert.subjectX500Principal.name)
        assertEquals(notBefore.time, cert.notBefore.time)
        assertEquals(notAfter.time, cert.notAfter.time)
    }
}
