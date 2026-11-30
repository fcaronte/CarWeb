// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.direct.ProjectionAudio

/**
 * Tiene viva la condivisione dello schermo per il mirroring di Altre App quando non c'è già una sessione diretta ad
 * averla (per esempio con Android Auto classico, senza modalità diretta): un servizio in primo piano a parte, così il
 * consenso per il mirroring non dipende dall'essere in modalità diretta. `ProjectionAudio` è condivisa e contata
 * ([ProjectionAudio.acquire]/[ProjectionAudio.releaseRef]): se una sessione diretta la sta usando insieme a questo
 * servizio, chiudersi per primo non la toglie all'altro.
 */
class ScreenMirrorService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ProjectionAudio.acquire()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!startInForeground()) {
            // Il sistema ha rifiutato il tipo mediaProjection (per esempio nessun consenso ancora preso): niente da tenere
            // acceso, meglio chiudersi che restare un servizio in primo piano senza una notifica vera (crash certo altrimenti)
            stopSelf()
            return START_NOT_STICKY
        }
        ProjectionAudio.adopt(this)
        if (!ProjectionAudio.isActive()) {
            // Il consenso non c'era e non è arrivato (per esempio il servizio è stato riavviato dal sistema): niente da tenere acceso
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Solo qui, non quando si chiude una singola scheda di Altre App: il permesso dato una volta deve bastare
        // per tutte le app aperte dopo, senza richiederlo di nuovo (segnalato dall'utente, 29/11/2026)
        ScreenMirror.onMirroringStopped(this)
        ProjectionAudio.releaseRef()
        super.onDestroy()
    }

    /** Vero se `startForeground` è andato a buon fine (mai lasciarlo non gestito: senza, l'eccezione fa crashare l'app). */
    private fun startInForeground(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.vapp_mirror_notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.vapp_mirror_notification_title))
            .setSmallIcon(R.drawable.ic_notification_car)
            .setOngoing(true)
            .addAction(
                0, getString(R.string.vapp_mirror_notification_stop),
                PendingIntent.getService(
                    this, 0, Intent(this, ScreenMirrorService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (error: Exception) {
            Log.w(TAG, "startForeground refused: ${error.javaClass.simpleName} ${error.message}")
            false
        }
    }

    companion object {
        private const val TAG = "ScreenMirrorService"
        private const val CHANNEL = "screen_mirror"
        private const val NOTIFICATION_ID = 7312
        private const val ACTION_STOP = "com.fcaronte.aabrowser.smartphone.MIRROR_STOP"

        /** Avvia il servizio: prende la proiezione già concessa (se c'è) o quella che arriva subito dopo (consenso appena dato). */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, ScreenMirrorService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenMirrorService::class.java).setAction(ACTION_STOP))
        }
    }
}
