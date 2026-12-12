// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Context
import net.prototux.aare.aap.PhoneIdentity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/**
 * Un certificato da AUTORADIO per il punto 7 (Android Auto nativo dentro CarWeb, 04/12/2026): quello di
 * un'autoradio JVC Kenwood vera, firmato da Google ("Google Automotive Link", stesso emittente che
 * [DirectCertificate] controlla per il certificato da telefono), finito nei progetti open source
 * (aasdk/OpenAuto/Crankshaft, che con questo girano da anni contro Android Auto vero — Waze e Maps compresi,
 * secondo l'utente) e pubblicato con la sua chiave privata in chiaro: chiunque lo scarica può presentarsi come
 * quell'autoradio. Se il repository sparisce, i due file si importano a mano ([importFiles]).
 *
 * Diverso dal certificato da TELEFONO di [DirectCertificate] (quello vale per quando CarWeb fa il telefono nella
 * modalità diretta normale; questo per quando CarWeb finge di essere l'autoradio verso Android Auto vero, nel
 * solo «Android Auto dentro CarWeb»). Mai nell'APK né nel repository: si scarica solo dopo che l'utente ha acceso
 * la funzione, dallo stesso repository che il progetto aasdk usa (`opencardev/aasdk`, erede di `f1xpl/aasdk`).
 */
object HeadUnitCertificate {
    private const val CERT_URL = "https://raw.githubusercontent.com/opencardev/aasdk/master/cert/headunit.crt"
    private const val KEY_URL = "https://raw.githubusercontent.com/opencardev/aasdk/master/cert/headunit.key"

    private fun dir(context: Context) = File(context.filesDir, "direct").also { it.mkdirs() }
    private fun certFile(context: Context) = File(dir(context), "headunit-cert.pem")
    private fun keyFile(context: Context) = File(dir(context), "headunit-key.pem")

    fun stored(context: Context): Boolean = certFile(context).exists() && keyFile(context).exists()

    fun delete(context: Context) {
        certFile(context).delete()
        keyFile(context).delete()
    }

    /** L'identità da dare alla stretta di mano come autoradio, se è stata scaricata; altrimenti null. */
    fun identity(context: Context): PhoneIdentity? {
        val certPem = certFile(context).takeIf { it.exists() }?.readText() ?: return null
        val keyPem = keyFile(context).takeIf { it.exists() }?.readText() ?: return null
        return try {
            val cert = CertificateFactory.getInstance("X.509")
                .generateCertificate(certPem.byteInputStream()) as X509Certificate
            PhoneIdentity(cert, parseKey(keyPem))
        } catch (_: Exception) {
            null
        }
    }

    /** Se manca, lo scarica (blocca: da un thread che non è quello principale). Solo dopo che l'utente ha acceso la funzione. */
    fun ensureDownloaded(context: Context) {
        if (!stored(context)) download(context)
    }

    /** Blocca: da un thread che non è quello principale (come [DirectCertificate.download]). */
    fun download(context: Context) {
        val cert = get(CERT_URL)
        val key = get(KEY_URL)
        require(cert.contains("BEGIN CERTIFICATE")) { "no certificate" }
        require(key.contains("PRIVATE KEY")) { "no private key" }
        // Controllo minimo: è davvero un certificato leggibile e la chiave è la sua, prima di salvare
        val parsedCert = CertificateFactory.getInstance("X.509").generateCertificate(cert.byteInputStream())
        val parsedKey = parseKey(key)
        require(parsedCert is X509Certificate)
        requireNotNull(parsedKey)
        certFile(context).writeText(cert)
        keyFile(context).writeText(key)
    }

    /** Da due file scelti dall'utente, in qualunque ordine, per quando il repository non c'è più: certificato e chiave (PEM). */
    fun importFiles(context: Context, texts: List<String>) {
        val (cert, key) = pair(texts)
        certFile(context).writeText(cert)
        keyFile(context).writeText(key)
    }

    /** Il certificato e la sua chiave tra i testi scelti; lancia [DirectCertificate.Invalid] se mancano o non sono una coppia. */
    internal fun pair(texts: List<String>): Pair<String, String> {
        val cert = texts.firstOrNull { it.contains("BEGIN CERTIFICATE") } ?: throw DirectCertificate.Invalid("no certificate")
        val key = texts.firstOrNull { it.contains("PRIVATE KEY") } ?: throw DirectCertificate.Invalid("no private key")
        try {
            val leaf = CertificateFactory.getInstance("X.509").generateCertificate(cert.byteInputStream()) as X509Certificate
            DirectCertificate.requireKeyMatches(leaf, parseKey(key))
        } catch (error: Exception) {
            throw DirectCertificate.Invalid(error.message ?: "unreadable certificate or key")
        }
        return cert to key
    }

    private fun parseKey(pem: String): PrivateKey {
        val der = Base64.getMimeDecoder().decode(pem.lines().filter { !it.startsWith("-----") }.joinToString(""))
        // La chiave di aasdk è PKCS#1 ("RSA PRIVATE KEY"), non PKCS#8: KeyFactory capisce solo PKCS#8, quindi la
        // si avvolge nella struttura PKCS#8 che si aspetta (stesso DER, solo con l'intestazione giusta attorno)
        val pkcs8 = if (pem.contains("BEGIN RSA PRIVATE KEY")) pkcs1ToPkcs8(der) else der
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
    }

    private fun pkcs1ToPkcs8(pkcs1: ByteArray): ByteArray {
        // AlgorithmIdentifier SEQUENCE { OID rsaEncryption (1.2.840.113549.1.1.1), NULL }
        val rsaAlgorithmId = byteArrayOf(
            0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01,
            0x05, 0x00,
        )
        val version = byteArrayOf(0x02, 0x01, 0x00)
        return tlv(0x30, version + tlv(0x30, rsaAlgorithmId) + tlv(0x04, pkcs1))
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len < 0x100 -> { out.write(0x81); out.write(len) }
            else -> { out.write(0x82); out.write(len shr 8); out.write(len and 0xff) }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("User-Agent", "CarWeb")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}
