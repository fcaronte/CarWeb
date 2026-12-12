// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Senza Shizuku l'audio verso l'autoradio passa dalla condivisione dello schermo di Android: questa schermata chiede il consenso
 * (va dato a ogni collegamento) e, se arriva, avvia il collegamento. Un avviso breve dice di scegliere «Tutto lo schermo»: con
 * «Una sola app» si sentirebbe solo quella. Non ha `noHistory`: la finestra del sistema che si apre sopra la farebbe chiudere
 * prima della risposta.
 */
class DirectProjectionActivity : Activity() {
    /** Vero se questa istanza ha avviato [com.fcaronte.aabrowser.smartphone.ScreenMirrorService.guard]: solo allora va fermato
     * se il consenso non arriva (altrimenti si fermerebbe una condivisione già in corso di qualcun altro). */
    private var guardStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Come DirectConnectActivity: senza questo il consenso resta in coda dietro il blocco schermo invece di
        // comparire subito (06/12/2026). Su un blocco con PIN/sequenza l'utente deve comunque sbloccare per
        // rispondere al consenso di sistema (Android non lo permette altrimenti), ma almeno compare da solo
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        AppSettings.init(applicationContext)
        val thenApply = intent?.getBooleanExtra(EXTRA_THEN_APPLY, false) == true
        val refreshAudio = intent?.getBooleanExtra(EXTRA_REFRESH_AUDIO, false) == true
        val mirror = intent?.getBooleanExtra(EXTRA_MIRROR, false) == true
        // L'indirizzo passato da chi apre questa schermata (il tasto «Collega ora» delle Impostazioni manda quello scelto lì,
        // non per forza quello che darebbe DirectCars.target()); senza, si cade sulla scelta automatica di sempre
        val address = intent?.getStringExtra(EXTRA_ADDRESS) ?: DirectCars.target().orEmpty()
        // Il mirroring di Altre App non dipende dalla modalità diretta (si usa anche con Android Auto classico): salta
        // il controllo della modalità diretta. Senza un'auto scelta si chiede comunque il consenso quando è per il server
        // di prova (`thenApply`) o per attivare l'audio di una sessione già in corso (`refreshAudio`)
        if (!mirror && (!AppSettings.directMode.value || (!thenApply && !refreshAudio && address.isEmpty()))) {
            Log.i("DirectMode", "screen sharing request: direct mode off or no head unit chosen")
            finish()
            return
        }
        // Col consenso già dato non compare nessuna finestra: non c'è niente da scegliere
        if (!AutoScreenShare.projectionAllowed(this)) Toast.makeText(this, R.string.direct_projection_hint, Toast.LENGTH_LONG).show()
        // Tiene il processo in primo piano mentre si aspetta il consenso: su alcuni telefoni, se nel frattempo un'altra app
        // torna in primo piano, questa attività viene eliminata dal sistema prima che il consenso arrivi (log del 05/12/2026:
        // "recent-task-trimmed"), perdendo in silenzio un consenso che l'utente ha dato. Se una condivisione è già attiva
        // (un'altra app aperta prima) non serve, ed è anche l'unico caso in cui non va fermata dopo (non è nostra)
        guardStarted = mirror && !ProjectionAudio.isActive()
        if (guardStarted) com.fcaronte.aabrowser.smartphone.ScreenMirrorService.guard(this)
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Android 14+: il consenso per tutto lo schermo del telefono, senza la scelta di una sola app
        val request = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(request, REQUEST)
        } catch (error: Exception) {
            Log.w("DirectMode", "screen sharing request failed: ${error.javaClass.simpleName}")
            if (guardStarted) com.fcaronte.aabrowser.smartphone.ScreenMirrorService.stop(this)
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST) {
            // Libera subito il blocco di ScreenMirror.requestMirroring, concessa o no (vale solo per il mirroring
            // di Altre App: senza EXTRA_MIRROR non era mai stato alzato, quindi qui è sempre un no-op sicuro)
            com.fcaronte.aabrowser.smartphone.ScreenMirror.mirrorRequestResolved()
            if (resultCode == RESULT_OK && data != null) {
                Log.i("DirectMode", "screen sharing allowed")
                ProjectionAudio.setConsent(resultCode, data)
                when {
                    intent?.getBooleanExtra(EXTRA_MIRROR, false) == true ->
                        com.fcaronte.aabrowser.smartphone.ScreenMirrorService.start(this)
                    intent?.getBooleanExtra(EXTRA_THEN_APPLY, false) == true -> DirectModeService.apply(this)
                    // La sessione (video, tocchi) è già in corso: non si ricollega, si fa solo ripartire l'audio
                    intent?.getBooleanExtra(EXTRA_REFRESH_AUDIO, false) == true -> DirectModeService.refreshAudio(this)
                    else -> (intent?.getStringExtra(EXTRA_ADDRESS) ?: DirectCars.target().orEmpty())
                        .takeIf { it.isNotEmpty() }?.let { DirectModeService.connectWireless(this, it) }
                }
            } else {
                Log.i("DirectMode", "screen sharing refused: no link started")
                if (guardStarted) com.fcaronte.aabrowser.smartphone.ScreenMirrorService.stop(this)
            }
        }
        finish()
    }

    companion object {
        private const val REQUEST = 4021

        /** Nessun'auto da collegare: dopo il consenso si riprova solo `DirectModeService.apply()` (per esempio il server di prova). */
        const val EXTRA_THEN_APPLY = "then_apply"

        /** Dal tasto «Attiva l'audio» della notifica: dopo il consenso si fa solo ripartire l'audio della sessione in corso. */
        const val EXTRA_REFRESH_AUDIO = "refresh_audio"

        /** L'auto da collegare dopo il consenso (indirizzo Bluetooth); senza, si usa `DirectCars.target()`. */
        const val EXTRA_ADDRESS = "address"

        /** Il mirroring senza Shizuku di Altre App (non la modalità diretta): dopo il consenso avvia `ScreenMirrorService`. */
        const val EXTRA_MIRROR = "mirror"
    }
}
