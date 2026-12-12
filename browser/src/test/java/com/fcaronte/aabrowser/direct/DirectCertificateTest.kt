package com.fcaronte.aabrowser.direct

import net.prototux.aare.aap.cert.SelfSignedCertificate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * I controlli su un certificato scaricato. La CA di Google non può firmare certificati di prova: qui se ne usano di
 * autofirmati (un certificato autofirmato è la sua stessa CA) e si fissa la loro impronta. Da AARE (CertificateDownloadTest).
 */
class DirectCertificateTest {
    private val a = SelfSignedCertificate.generate("A")
    private val b = SelfSignedCertificate.generate("B")
    private val aCert = pem("CERTIFICATE", a.certificate.encoded)
    private val aKey = pem("PRIVATE KEY", a.keyPair.private.encoded)
    private val aPin = DirectCertificate.sha256(a.certificate.encoded)

    @Test fun acceptsPinnedCaAndMatchingKey() = DirectCertificate.check(aCert, aKey, aPin)

    @Test fun rejectsChainWithoutThePinnedCa() {
        assertThrows(IllegalStateException::class.java) { DirectCertificate.check(aCert, aKey) }
    }

    @Test fun rejectsLeafNotSignedByThePinnedCa() {
        val chain = aCert + pem("CERTIFICATE", b.certificate.encoded)
        assertThrows(IllegalStateException::class.java) {
            DirectCertificate.check(chain, aKey, DirectCertificate.sha256(b.certificate.encoded))
        }
    }

    @Test fun rejectsKeyOfAnotherCertificate() {
        assertThrows(IllegalArgumentException::class.java) {
            DirectCertificate.check(aCert, pem("PRIVATE KEY", b.keyPair.private.encoded), aPin)
        }
    }

    @Test fun readsTheExpiryDate() {
        assertTrue(DirectCertificate.notAfter(aCert).after(java.util.Date()))
    }

    @Test fun okIsNoError() = assertNull(DirectCertificate.statusError(200))

    @Test fun goneRepositoryIsUnavailable() {
        for (code in listOf(404, 410, 451)) assertTrue(DirectCertificate.statusError(code) is DirectCertificate.Unavailable)
    }

    @Test fun otherErrorsAreNotUnavailable() {
        for (code in listOf(403, 429, 500, 503)) assertFalse(DirectCertificate.statusError(code) is DirectCertificate.Unavailable)
    }

    @Test fun headUnitImportTakesTheTwoFilesInAnyOrder() {
        assertTrue(HeadUnitCertificate.pair(listOf(aKey, aCert)) == (aCert to aKey))
    }

    @Test fun headUnitImportRejectsWrongFiles() {
        val otherKey = pem("PRIVATE KEY", b.keyPair.private.encoded)
        assertThrows(DirectCertificate.Invalid::class.java) { HeadUnitCertificate.pair(listOf(aCert, otherKey)) }
        assertThrows(DirectCertificate.Invalid::class.java) { HeadUnitCertificate.pair(listOf(aCert)) }
    }

    @Test fun usbModelsMatchTheFilter() {
        assertTrue("Android Auto" in UsbAccessoryTransport.MODELS)
        assertTrue("Android Open Automotive Protocol" in UsbAccessoryTransport.MODELS)
        assertFalse("Android" in UsbAccessoryTransport.MODELS)
    }

    private fun pem(type: String, der: ByteArray) =
        "-----BEGIN $type-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END $type-----\n"
}
