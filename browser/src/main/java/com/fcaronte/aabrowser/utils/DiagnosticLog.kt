// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import android.content.Context
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter

/**
 * Un file di log scritto dalla nostra app, indipendente dal buffer di sistema di `logcat` (condiviso con tutto il
 * telefono: con molto rumore di altre app o del sistema le righe utili di CarWeb sparivano prima che l'utente le
 * condividesse, segnalato più volte il 05-06/12/2026 con log esportati che non contenevano mai il momento del
 * problema). Ogni riga `DiagnosticLog.i/w/d` va sia al logcat normale (per chi guarda con `adb logcat`) sia a questo
 * file, che non viene mai toccato dal rumore di altre app. Resta piccolo (rotazione a [MAX_BYTES]) e sopravvive a un
 * arresto forzato dell'app (scritto subito, non solo in memoria).
 */
object DiagnosticLog {
    private const val FILE_NAME = "diagnostic_log.txt"
    private const val MAX_BYTES = 2 * 1024 * 1024L

    private lateinit var appContext: Context
    private var writer: BufferedWriter? = null
    private var bytesWritten = 0L
    private val lock = Any()

    fun init(context: Context) {
        synchronized(lock) {
            appContext = context.applicationContext
            openWriter()
        }
    }

    fun i(tag: String, message: String) {
        Log.i(tag, message)
        append('I', tag, message)
    }

    fun w(tag: String, message: String) {
        Log.w(tag, message)
        append('W', tag, message)
    }

    fun d(tag: String, message: String) {
        Log.d(tag, message)
        append('D', tag, message)
    }

    /** Il contenuto del file (per "Condividi log"): può essere vuoto se [init] non è ancora stata chiamata. */
    fun readAll(): String = synchronized(lock) {
        if (!::appContext.isInitialized) return ""
        runCatching { writer?.flush() }
        runCatching { file().readText() }.getOrDefault("")
    }

    private fun file(): File = File(appContext.noBackupFilesDir, FILE_NAME)

    private fun openWriter() {
        writer = runCatching {
            val f = file()
            bytesWritten = f.length()
            BufferedWriter(FileWriter(f, true))
        }.getOrNull()
    }

    private fun append(level: Char, tag: String, message: String) {
        synchronized(lock) {
            if (!::appContext.isInitialized) return
            val w = writer ?: return
            runCatching {
                val line = "${System.currentTimeMillis()} $level $tag: $message\n"
                w.write(line)
                w.flush()
                bytesWritten += line.length
                if (bytesWritten > MAX_BYTES) rotate()
            }
        }
    }

    /** Tiene solo la metà più recente, così il file non cresce senza limite in una sessione lunga. */
    private fun rotate() {
        runCatching {
            writer?.close()
            val f = file()
            val text = f.readText()
            val kept = text.substring(text.length / 2)
            f.writeText(kept)
            bytesWritten = kept.toByteArray().size.toLong()
        }
        openWriter()
    }
}
