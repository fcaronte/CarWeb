// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import android.content.Context
import com.fcaronte.aabrowser.utils.DiagnosticLog
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * I video diretti scelti come salvaschermo (indirizzo di un file video): il salvaschermo riparte sempre dall'inizio e si ferma
 * dopo pochi minuti, quindi basta tenere su disco i primi [PREFIX_BYTES] del file, e alla riaccensione non si riscaricano.
 * È nella cache dell'app: la contano e la svuotano le Impostazioni («Cache»), e Android può toglierla da solo. Un video con
 * l'indice in fondo al file (mp4 non pensato per la rete) con solo l'inizio non parte: la pagina ripiega sull'indirizzo vero.
 * Mai negli indirizzi del registro.
 */
object SaverVideoCache {
    const val PREFIX_BYTES = 120L * 1024 * 1024
    private const val BUDGET_BYTES = 400L * 1024 * 1024
    private const val TAG = "Saver"
    private val running = ConcurrentHashMap.newKeySet<String>()

    private fun folder(context: Context) = File(context.cacheDir, "saver_video")

    private fun id(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private fun extension(url: String) =
        if (url.substringBefore('#').substringBefore('?').lowercase().endsWith(".webm")) "webm" else "mp4"

    /** La copia già scaricata di quell'indirizzo, se c'è. */
    fun file(context: Context, url: String): File? =
        File(folder(context), "${id(url)}.${extension(url)}").takeIf { it.isFile && it.length() > 0 }

    /** Scarica l'inizio in secondo piano (una volta sola per indirizzo); alla prossima apertura il salvaschermo lo usa. */
    fun ensure(context: Context, url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        val key = id(url)
        if (file(context, url) != null || !running.add(key)) return
        Thread({
            try {
                download(context, url, key)
            } catch (e: Exception) {
                DiagnosticLog.i(TAG, "video cache: download failed (${e.javaClass.simpleName})")
            } finally {
                running.remove(key)
            }
        }, "saver-video-cache").start()
    }

    private fun download(context: Context, url: String, key: String) {
        val dir = folder(context).apply { mkdirs() }
        val target = File(dir, "$key.${extension(url)}")
        val part = File(dir, "$key.tmp")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Range", "bytes=0-${PREFIX_BYTES - 1}")
        }
        try {
            if (connection.responseCode != 200 && connection.responseCode != 206) return
            var total = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (total < PREFIX_BYTES) {
                        val n = input.read(buffer, 0, minOf(buffer.size.toLong(), PREFIX_BYTES - total).toInt())
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        total += n
                    }
                }
            }
            if (total > 0 && part.renameTo(target)) {
                DiagnosticLog.i(TAG, "video cache: stored ${total / 1024 / 1024} MB")
                trim(dir)
            }
        } finally {
            connection.disconnect()
            if (part.exists()) part.delete()
        }
    }

    /** Sopra il limite si tolgono i più vecchi. */
    private fun trim(dir: File) {
        val files = dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }.toMutableList()
        var size = files.sumOf { it.length() }
        while (size > BUDGET_BYTES && files.size > 1) {
            val oldest = files.removeAt(0)
            size -= oldest.length()
            oldest.delete()
        }
    }
}
