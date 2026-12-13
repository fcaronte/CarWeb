// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.fcaronte.aabrowser.car.WideScreen
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * L'auto si è scollegata: le app del telefono aperte per il suo schermo non devono suonare sul telefono né tenerlo occupato.
 * La musica va subito in pausa (e riparte se l'auto torna entro [CLOSE_DELAY_MS]); passato quel tempo app e mirroring si
 * chiudono e il telefono si rilascia. Android Auto non sempre distrugge la sessione della Wide (visto chiudendo Open
 * Headunit, registro del 13/12/2026): senza, l'app restava "davanti", con il telefono sveglio e la schermata di attesa.
 */
object CarGone {
    // Il tempo di un ricollegamento senza fili, che passa dal Bluetooth e dal Wi-Fi
    private const val CLOSE_DELAY_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private var paused = false

    fun left(context: Context) {
        cancel()
        if (DirectState.active.value) return
        val app = context.applicationContext
        VirtualAppResume.carGone = true
        val appOpen = WideScreen.activeInstance?.hasOpenApp == true || VirtualApps.hasCarSession()
        // Il tasto va a chi sta suonando; senza chiedere il focus audio
        if (appOpen && app.getSystemService(AudioManager::class.java)?.isMusicActive == true) {
            mediaKey(app, KeyEvent.KEYCODE_MEDIA_PAUSE)
            paused = true
            DiagnosticLog.i("CarGone", "paused what was playing")
        }
        pending = Runnable {
            pending = null
            paused = false
            if (DirectState.active.value) return@Runnable
            DiagnosticLog.i("CarGone", "closing the phone apps and releasing the phone")
            WideScreen.activeInstance?.closeAppsForCarGone()
            VirtualApps.closeCarSessions()
            VirtualScreenPower.setCarGone(true)
            ScreenMirror.stopMirroring(app)
        }.also { main.postDelayed(it, CLOSE_DELAY_MS) }
    }

    fun back(context: Context) {
        cancel()
        VirtualAppResume.carGone = false
        VirtualScreenPower.setCarGone(false)
        if (paused) {
            paused = false
            mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)
            DiagnosticLog.i("CarGone", "the car is back: playing again")
        }
    }

    private fun mediaKey(context: Context, code: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun cancel() {
        pending?.let(main::removeCallbacks)
        pending = null
    }
}
