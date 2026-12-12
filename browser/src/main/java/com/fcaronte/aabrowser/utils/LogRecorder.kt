// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * La nostra copia del `logcat` di CarWeb, che dura molto di più di quello del telefono: due avvisi di sistema scritti a ogni
 * fotogramma di un video (e le righe del codificatore) erano quasi il 90% delle righe, e nel registro condiviso restavano tre
 * minuti (12/12/2026). Qui li scarta `logcat` stesso, che scrive a rotazione in pochi file fuori dai backup; filtrarli solo alla
 * condivisione non serviva, perché il registro di Android si era già sovrascritto. Parte con l'app e muore con lei.
 */
object LogRecorder {
    private const val TAG = "LogRecorder"
    private const val FILE_NAME = "logcat.txt"
    private const val FILE_KB = 1024
    private const val OLD_FILES = 4

    /** Etichette zittite: rumore di sistema, niente che aiuti a capire un problema. */
    private val NOISE = listOf("View:S", "qdgralloc:S", "CCodecConfig:S")

    private var process: java.lang.Process? = null

    /** Le righe scritte da quando è partito questo processo, poi quelle nuove man mano. */
    @Synchronized
    fun start(context: Context) {
        if (process != null) return
        val startedAt = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
        val since = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date(startedAt))
        val command = listOf(
            "logcat", "--uid=${Process.myUid()}", "-v", "threadtime", "-T", since,
            "-f", File(context.noBackupFilesDir, FILE_NAME).path, "-r", "$FILE_KB", "-n", "$OLD_FILES"
        ) + NOISE + "*:V"
        process = try {
            ProcessBuilder(command).redirectErrorStream(true).start()
        } catch (error: Exception) {
            Log.w(TAG, "not started: ${error.javaClass.simpleName} ${error.message}")
            null
        }
    }

    /** Tutto quello che è stato salvato, dal più vecchio; vuoto se la registrazione non è partita. */
    fun read(context: Context): String = files(context).filter { it.exists() }.joinToString("") { file ->
        runCatching { file.readText() }.getOrDefault("")
    }

    /** «Cancella dati» > registro: via i file salvati e si ricomincia. */
    @Synchronized
    fun clear(context: Context) {
        process?.destroy()
        process = null
        files(context).forEach { it.delete() }
        start(context)
    }

    // logcat.txt.4 è il più vecchio, logcat.txt quello che sta scrivendo
    private fun files(context: Context): List<File> =
        (OLD_FILES downTo 1).map { File(context.noBackupFilesDir, "$FILE_NAME.$it") } + File(context.noBackupFilesDir, FILE_NAME)
}
