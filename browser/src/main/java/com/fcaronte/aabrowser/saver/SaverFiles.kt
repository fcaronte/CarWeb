// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.utils.AppLog
import org.json.JSONObject
import java.io.File

/**
 * Le foto e i video del salvaschermo: una copia dell'app (restano anche se si spostano dalla galleria), le foto ridotte allo
 * schermo. In noBackupFilesDir: sono file personali, fuori da ogni backup. I nomi sono un numero che dà l'ordine di scelta;
 * il nome di ognuno (titolo del video o nome del file, o quello scritto dall'utente) è in un elenco a parte, per riconoscerlo.
 */
object SaverFiles {
    const val MAX_FILES = 50
    private const val MAX_VIDEO_BYTES = 200L * 1024 * 1024
    private const val MAX_EDGE = 1920
    private const val TAG = "Saver"
    private const val NAMES = "names.json"

    private fun folder(context: Context) = File(context.noBackupFilesDir, "saver")

    fun list(context: Context): List<File> =
        folder(context).listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".tmp") && it.name != NAMES }.sortedBy { it.name }

    fun isVideo(file: File) = file.extension == "mp4" || file.extension == "webm"

    private fun names(context: Context): JSONObject =
        runCatching { JSONObject(File(folder(context), NAMES).readText()) }.getOrDefault(JSONObject())

    /** Come si chiama il file nell'elenco: il nome salvato, altrimenti «Foto 3» o «Video 3». */
    fun labels(context: Context): List<Pair<String, String>> {
        val names = names(context)
        return list(context).mapIndexed { index, file ->
            val kind = if (isVideo(file)) R.string.saver_file_video else R.string.saver_file_photo
            file.name to names.optString(file.name).ifEmpty { context.getString(kind, index + 1) }
        }
    }

    fun rename(context: Context, fileName: String, label: String) {
        if (list(context).none { it.name == fileName }) return
        saveNames(context, names(context).put(fileName, label))
    }

    fun remove(context: Context, fileName: String) {
        val file = list(context).firstOrNull { it.name == fileName } ?: return
        file.delete()
        saveNames(context, names(context).apply { remove(fileName) })
        // Il numero può tornare in uso: chi aveva scelto questo file torna a tutti
        SaverScreen.entries.forEach {
            if (SaverSettings.storedFile(context, it) == fileName) SaverSettings.setFile(context, it, SaverSettings.ALL_FILES)
        }
    }

    private fun saveNames(context: Context, names: JSONObject) = File(folder(context), NAMES).writeText(names.toString())

    fun clear(context: Context) {
        folder(context).listFiles().orEmpty().forEach { it.delete() }
        // I numeri ripartono da capo: una scelta di prima indicherebbe un altro file
        SaverScreen.entries.forEach { SaverSettings.setFile(context, it, SaverSettings.ALL_FILES) }
    }

    // Il titolo scritto nel video, se c'è; altrimenti il nome del file senza estensione
    private fun title(context: Context, uri: Uri, video: Boolean): String {
        val written = if (!video) null else runCatching {
            MediaMetadataRetriever().use {
                it.setDataSource(context, uri)
                it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            }
        }.getOrNull()?.trim()
        if (!written.isNullOrEmpty()) return written
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull().orEmpty().substringBeforeLast('.')
    }

    /** Copia i file scelti dopo quelli che ci sono; restituisce quanti sono entrati. Da un thread di lavoro. */
    fun add(context: Context, uris: List<Uri>): Int {
        val target = folder(context).apply { mkdirs() }
        var next = (list(context).lastOrNull()?.nameWithoutExtension?.toIntOrNull() ?: 0) + 1
        var room = MAX_FILES - list(context).size
        var added = 0
        val names = names(context)
        for (uri in uris) {
            if (room <= 0) break
            val type = context.contentResolver.getType(uri).orEmpty()
            val name = "%04d".format(java.util.Locale.ROOT, next)
            val temp = File(target, "$name.tmp")
            val saved = runCatching {
                when {
                    type.startsWith("video/") -> copyVideo(context, uri, temp) &&
                        temp.renameTo(File(target, name + if (type == "video/webm") ".webm" else ".mp4"))
                    type.startsWith("image/") -> copyImage(context, uri, temp) && temp.renameTo(File(target, "$name.jpg"))
                    else -> false
                }
            }.onFailure { AppLog.w(TAG, "File not added: ${it.javaClass.simpleName}") }.getOrDefault(false)
            temp.delete()
            if (saved) {
                val stored = list(context).firstOrNull { it.nameWithoutExtension == name }?.name
                if (stored != null) names.put(stored, title(context, uri, type.startsWith("video/")))
                added++
                next++
                room--
            }
        }
        if (added > 0) saveNames(context, names)
        return added
    }

    private fun copyVideo(context: Context, uri: Uri, target: File): Boolean {
        context.contentResolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_VIDEO_BYTES) return false
                    output.write(buffer, 0, read)
                }
            }
        } ?: return false
        return true
    }

    // ImageDecoder applica da sé la rotazione scritta nella foto e legge anche le HEIC, che la WebView non mostra
    private fun copyImage(context: Context, uri: Uri, target: File): Boolean {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val edge = maxOf(info.size.width, info.size.height)
            if (edge > MAX_EDGE) {
                decoder.setTargetSize(
                    (info.size.width.toLong() * MAX_EDGE / edge).toInt().coerceAtLeast(1),
                    (info.size.height.toLong() * MAX_EDGE / edge).toInt().coerceAtLeast(1)
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }.also { bitmap.recycle() }
    }
}
