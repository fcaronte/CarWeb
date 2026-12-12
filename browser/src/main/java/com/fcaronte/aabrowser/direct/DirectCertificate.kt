package com.fcaronte.aabrowser.direct

import android.content.Context
import net.prototux.aare.aap.PhoneIdentity
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Date

/**
 * Il certificato che il telefono presenta all'autoradio. Le autoradio di serie accettano solo quello di Android Auto (emesso da
 * «Google Automotive Link»): si importa da un file (certificato e chiave, PEM) o si scarica dal repository pubblico
 * iscle/android-auto-certificates, quando l'utente lo chiede, accendendo la modalità diretta senza certificato (da solo) o col rinnovo automatico. Mai nell'APK, mai nei
 * backup. Senza niente di tutto questo si usa un certificato proprio, che va bene per le autoradio di prova.
 *
 * Il controllo del download (la catena arriva alla CA di Google fissata sotto, la CA ha firmato il certificato, la chiave è la sua)
 * e il modo di scaricare vengono da AARE (net.prototux.aare.cert.CertificateDownload, GPL-3.0-or-later).
 */
object DirectCertificate {
    const val SOURCE = "https://github.com/iscle/android-auto-certificates"
    private const val BASE = "https://raw.githubusercontent.com/iscle/android-auto-certificates/main/android-auto/latest"

    /** SHA-256 del certificato della CA «Google Automotive Link» di cui si fidano le autoradio. */
    internal const val GAL_CA_SHA256 = "49e52efc13ad2ed09f204c3b10698bd84bb7105f510558aa14b8119a5c4ad17f"

    /** Quanti giorni prima della scadenza il rinnovo automatico cerca quello nuovo. */
    const val RENEW_BEFORE_DAYS = 14

    class Downloaded(val version: String, val certPem: String, val keyPem: String)

    /** Il repository o i suoi file non ci sono più (cancellati, resi privati, tolti: 404, 410, 451). */
    class Unavailable(val code: Int) : IOException("certificate repository unavailable (HTTP $code)")

    /** Il file è arrivato ma non passa [check]. */
    class Invalid(message: String) : Exception(message)

    enum class Origin { DOWNLOADED, IMPORTED }

    class Stored(val origin: Origin, val version: String?, val notAfter: Date, val expired: Boolean)

    // ------------------------------------------------------------------ che cosa c'è

    private fun dir(context: Context) = File(context.filesDir, "direct").also { it.mkdirs() }

    private fun certFile(context: Context) = File(dir(context), "phone-cert.pem")
    private fun keyFile(context: Context) = File(dir(context), "phone-key.pem")
    private fun metaFile(context: Context) = File(dir(context), "phone-meta.json")

    /** Quello che si usa ora, o null se non c'è niente di salvato. */
    fun stored(context: Context): Stored? {
        val cert = certFile(context).takeIf { it.exists() }?.readText() ?: return null
        return try {
            val meta = metaFile(context).takeIf { it.exists() }?.let { JSONObject(it.readText()) }
            val until = notAfter(cert)
            Stored(
                origin = if (meta?.optString("origin") == "downloaded") Origin.DOWNLOADED else Origin.IMPORTED,
                version = meta?.optString("version")?.takeIf { it.isNotEmpty() },
                notAfter = until,
                expired = until.before(Date()),
            )
        } catch (_: Exception) {
            null
        }
    }

    /** L'identità da dare al protocollo: quella salvata, se c'è e non è scaduta, altrimenti null (si usa un certificato proprio). */
    fun identity(context: Context): PhoneIdentity? {
        val certPem = certFile(context).takeIf { it.exists() }?.readText() ?: return null
        val keyPem = keyFile(context).takeIf { it.exists() }?.readText() ?: return null
        return try {
            val chain = parseChain(certPem)
            if (chain.first().notAfter.before(Date())) return null
            PhoneIdentity(chain.first(), parseKey(keyPem), chain.drop(1))
        } catch (_: Exception) {
            null
        }
    }

    fun delete(context: Context) {
        certFile(context).delete()
        keyFile(context).delete()
        metaFile(context).delete()
    }

    /** Salva un certificato e la sua chiave (PEM). [origin] DOWNLOADED solo dopo [check]; un file importato deve almeno combaciare. */
    fun save(context: Context, certPem: String, keyPem: String, origin: Origin, version: String? = null) {
        validatePair(certPem, keyPem)
        certFile(context).writeText(certPem)
        keyFile(context).writeText(keyPem)
        metaFile(context).writeText(
            JSONObject().put("origin", if (origin == Origin.DOWNLOADED) "downloaded" else "imported")
                .put("version", version.orEmpty()).put("saved", System.currentTimeMillis()).toString()
        )
    }

    /** Da due file scelti dall'utente, in qualunque ordine: serve un certificato e una chiave. */
    fun importFiles(context: Context, texts: List<String>) {
        val cert = texts.firstOrNull { it.contains("BEGIN CERTIFICATE") } ?: throw Invalid("no certificate")
        val key = texts.firstOrNull { it.contains("PRIVATE KEY") } ?: throw Invalid("no private key")
        save(context, cert, key, Origin.IMPORTED)
    }

    // ------------------------------------------------------------------ download e rinnovo

    /** Blocca: da un thread che non è quello principale. Lancia [Unavailable], un altro [IOException] o [Invalid]. */
    fun fetch(): Downloaded {
        val version = latestVersion()
        val cert = get("$BASE/certificate.pem")
        val key = get("$BASE/private-key.pem")
        runCatching { check(cert, key) }.onFailure { throw Invalid(it.message ?: it.toString()) }
        return Downloaded(version, cert, key)
    }

    fun download(context: Context): Stored {
        val file = fetch()
        save(context, file.certPem, file.keyPem, Origin.DOWNLOADED, file.version)
        return stored(context) ?: throw Invalid("not saved")
    }

    /** La versione che il repository serve ora (la build di Android Auto da cui viene), senza i file. */
    fun latestVersion(): String = JSONObject(get("$BASE/metadata.json")).optString("version").ifBlank { "latest" }

    /**
     * Il rinnovo automatico (solo se l'utente lo ha acceso e il certificato è uno scaricato): cerca quello nuovo quando manca poco
     * alla scadenza, o è scaduto, o il repository ne serve uno di una versione diversa. Blocca. Vero se ne ha salvato uno nuovo.
     */
    fun renewIfNeeded(context: Context, now: Date = Date()): Boolean {
        val current = stored(context) ?: return false
        if (current.origin != Origin.DOWNLOADED) return false
        val soon = current.notAfter.time - now.time < RENEW_BEFORE_DAYS * DAY_MS
        val newer = try {
            latestVersion() != current.version
        } catch (_: Exception) {
            return false
        }
        if (!soon && !newer) return false
        return try {
            download(context)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Accesa la modalità diretta (o all'avvio dell'app con la modalità accesa) senza nessun certificato salvato: lo scarica da solo
     * e accende il rinnovo automatico, in un thread suo. Il certificato serve a quasi tutte le auto e non c'è ragione di far
     * cercare il tasto. Se non c'è rete non succede niente: ci si riprova all'avvio successivo. Chi vuole un file suo lo importa
     * dalla parte avanzata (un certificato importato non si tocca mai).
     */
    fun ensureDownloaded(context: Context) {
        val app = context.applicationContext
        if (stored(app) != null) return
        Thread({
            try {
                download(app)
                com.fcaronte.aabrowser.settings.AppSettings.setDirectCertAuto(app, true)
                com.fcaronte.aabrowser.utils.AppLog.i("DirectCertificate", "no certificate saved: downloaded one")
            } catch (error: Exception) {
                com.fcaronte.aabrowser.utils.AppLog.i("DirectCertificate", "automatic download failed: ${error.javaClass.simpleName}")
            }
        }, "carweb-direct-cert").start()
    }

    /**
     * Il rinnovo automatico, una volta al giorno al massimo ([force] lo fa subito): se l'utente lo ha acceso, in un thread suo.
     * Si chiama all'avvio dell'app e quando si accende l'opzione.
     */
    fun autoRenewIfDue(context: Context, force: Boolean = false) {
        if (!com.fcaronte.aabrowser.settings.AppSettings.directCertAuto.value) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("direct_mode", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("last_renew_check", 0L) < DAY_MS) return
        prefs.edit().putLong("last_renew_check", now).apply()
        Thread({
            val renewed = renewIfNeeded(app)
            com.fcaronte.aabrowser.utils.AppLog.i("DirectCertificate", "renew check done, new certificate: $renewed")
        }, "carweb-direct-renew").start()
    }

    // ------------------------------------------------------------------ controlli

    internal fun notAfter(certPem: String): Date = parseChain(certPem).first().notAfter

    /** Il certificato è emesso dalla CA con SHA-256 [caSha256] e la chiave è la sua. */
    internal fun check(certPem: String, keyPem: String, caSha256: String = GAL_CA_SHA256) {
        val chain = parseChain(certPem)
        val leaf = chain.firstOrNull() ?: error("no certificate in the download")
        val ca = chain.firstOrNull { sha256(it.encoded) == caSha256 }
            ?: error("the downloaded certificate isn't issued by Google Automotive Link")
        runCatching { leaf.verify(ca.publicKey) }.getOrElse { error("the downloaded certificate isn't signed by Google Automotive Link") }
        requireKeyMatches(leaf, parseKey(keyPem))
    }

    /** Per un file importato: il certificato e la chiave devono almeno essere una coppia. */
    private fun validatePair(certPem: String, keyPem: String) {
        val leaf = try {
            parseChain(certPem).first()
        } catch (error: Exception) {
            throw Invalid("unreadable certificate")
        }
        try {
            requireKeyMatches(leaf, parseKey(keyPem))
        } catch (error: IllegalArgumentException) {
            throw Invalid(error.message ?: "key does not match")
        } catch (error: Exception) {
            throw Invalid("unreadable key")
        }
    }

    internal fun requireKeyMatches(leaf: X509Certificate, key: PrivateKey) {
        val algorithm = if (key.algorithm == "EC") "SHA256withECDSA" else "SHA256withRSA"
        val probe = "CarWeb".toByteArray()
        val signature = Signature.getInstance(algorithm).apply { initSign(key); update(probe) }.sign()
        val matches = Signature.getInstance(algorithm).apply { initVerify(leaf.publicKey); update(probe) }.verify(signature)
        require(matches) { "the key doesn't match the certificate" }
    }

    private fun parseChain(pem: String): List<X509Certificate> =
        CertificateFactory.getInstance("X.509").generateCertificates(pem.byteInputStream()).map { it as X509Certificate }

    private fun parseKey(pem: String): PrivateKey {
        val der = Base64.getMimeDecoder().decode(pem.lines().filter { !it.startsWith("-----") }.joinToString(""))
        val spec = PKCS8EncodedKeySpec(der)
        return runCatching { KeyFactory.getInstance("RSA").generatePrivate(spec) }
            .getOrElse { KeyFactory.getInstance("EC").generatePrivate(spec) }
    }

    internal fun sha256(der: ByteArray) = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

    /** Null per un successo; 404/410/451 dicono che i file non ci sono più, il resto può essere passeggero. */
    internal fun statusError(code: Int): IOException? = when (code) {
        HttpURLConnection.HTTP_OK -> null
        HttpURLConnection.HTTP_NOT_FOUND, HttpURLConnection.HTTP_GONE, 451 -> Unavailable(code)
        else -> IOException("HTTP $code")
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        connection.setRequestProperty("User-Agent", "CarWeb")
        try {
            statusError(connection.responseCode)?.let { throw it }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000
}
