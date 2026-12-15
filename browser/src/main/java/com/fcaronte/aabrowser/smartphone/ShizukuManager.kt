package com.fcaronte.aabrowser.smartphone

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import rikka.shizuku.Shizuku

object ShizukuManager {
    private const val TAG = "ShizukuManager"
    private const val PERMISSION_REQUEST_CODE = 1001

    private val SHIZUKU_PACKAGES = arrayOf(
        "moe.shizuku.privileged.api",
        "moe.shizuku.manager",
        "moe.shizuku.next",
        "ri.shizuku.server",
        "rikka.shizuku"
    )

    private val CONTENT_URIS = arrayOf(
        "content://moe.shizuku.privileged.api",
        "content://moe.shizuku.manager",
        "content://moe.shizuku.next",
        "content://ri.shizuku.server",
        "content://rikka.shizuku"
    )

    /**
     * Attempts to query Shizuku content providers directly to obtain and attach the live IBinder.
     */
    fun tryBindShizuku(context: Context): Boolean {
        if (isShizukuRunning()) return true
        val cr = context.contentResolver
        for (uriString in CONTENT_URIS) {
            try {
                val uri = Uri.parse(uriString)
                val reply = cr.call(uri, "BINDER", null, null)
                if (reply != null) {
                    reply.classLoader = ShizukuManager::class.java.classLoader
                    val binder = reply.getBinder("shizuku:binder")
                    if (binder != null && binder.isBinderAlive) {
                        try {
                            val method = Shizuku::class.java.getDeclaredMethod("attachBinder", IBinder::class.java)
                            method.isAccessible = true
                            method.invoke(null, binder)
                            Log.i(TAG, "Successfully attached Shizuku binder from $uriString")
                            return true
                        } catch (e: Throwable) {
                            Log.e(TAG, "Error attaching Shizuku binder via reflection", e)
                        }
                    }
                }
            } catch (e: Throwable) {
                // try next authority
            }
        }
        return isShizukuRunning()
    }

    /** Apre l'app di Shizuku (o di Shizuku Next) sul telefono, per avviarla: false se non è installata o Android non la lascia partire. */
    fun openApp(context: Context): Boolean {
        for (pkg in SHIZUKU_PACKAGES) {
            val intent = try {
                context.packageManager.getLaunchIntentForPackage(pkg)
            } catch (_: Throwable) {
                null
            } ?: continue
            return try {
                context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Throwable) {
                false
            }
        }
        return false
    }

    /** Stato di Shizuku per chi deve usarlo: la pagina "Altre App" lo mostra (verde solo con [READY]). */
    enum class Status { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

    internal fun statusOf(installed: Boolean, running: Boolean, permission: Boolean): Status = when {
        running && permission -> Status.READY
        running -> Status.NO_PERMISSION
        installed -> Status.NOT_RUNNING
        else -> Status.NOT_INSTALLED
    }

    /**
     * «Usa il mirroring» scelto dall'avviso di Shizuku fermo o senza permesso: vale finché il processo vive, non è
     * un'impostazione (la volta dopo l'avviso torna, e Shizuku avviato ha comunque la precedenza).
     */
    var useMirroring by mutableStateOf(false)

    /**
     * Shizuku c'è ma non si può usare: invece di passare al mirroring senza dire niente (lo schermo restava nero e non si
     * capiva perché, utente 14/12/2026) si mostra un avviso. Senza Shizuku installato si va dritti al mirroring.
     */
    fun needsNotice(status: Status): Boolean =
        !useMirroring && (status == Status.NOT_RUNNING || status == Status.NO_PERMISSION)

    /**
     * Stato attuale. Se Shizuku gira basta una chiamata leggera; altrimenti si cerca se è installato e si prova ad
     * agganciare il suo binder (le chiamate al suo provider sono più pesanti).
     */
    fun status(context: Context): Status {
        if (isShizukuRunning()) return statusOf(installed = true, running = true, permission = hasPermission())
        // Il binder lo spinge Shizuku nel processo dell'app quando nasce o cambia stato: in un processo avviato dall'auto
        // può non essere ancora arrivato. Prima si prova a prenderlo, poi si dice che non gira (se arriva dopo, chi mostra
        // l'errore riprova da sé: registerListeners)
        tryBindShizuku(context)
        val running = isShizukuRunning()
        val installed = running || SHIZUKU_PACKAGES.any { pkg ->
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }
        return statusOf(installed, running, permission = running && hasPermission())
    }

    /**
     * Checks whether Shizuku or Shizuku Next app is installed on the device via PackageManager or API check.
     */
    fun isShizukuInstalled(context: Context? = null): Boolean {
        if (context != null) {
            val pm = context.packageManager
            for (pkg in SHIZUKU_PACKAGES) {
                try {
                    pm.getPackageInfo(pkg, 0)
                    return true
                } catch (_: Throwable) {}
            }
            tryBindShizuku(context)
        }
        return try {
            Shizuku.getVersion() > 0
        } catch (_: Throwable) {
            try {
                Shizuku.pingBinder()
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * Checks whether the Shizuku service is running and binder is alive.
     */
    fun isShizukuRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (e: Throwable) {
            false
        }
    }

    /**
     * Checks whether permission has been granted to use Shizuku.
     */
    fun hasPermission(): Boolean {
        return try {
            // Senza Shizuku avviato il controllo lancia un'eccezione: riempiva il registro a ogni ridisegno
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (e: Throwable) {
            Log.e(TAG, "Error checking Shizuku permission", e)
            false
        }
    }

    /**
     * Chiede a Shizuku il permesso all'utente. false se non si è potuto chiedere: Shizuku spento (la sua API lancia
     * un'eccezione senza servizio attivo, e prima così non si vedeva niente) o una versione precedente alla 11, che
     * non ha il permesso per le app. Il motivo va nel log.
     */
    fun requestPermission(requestCode: Int = PERMISSION_REQUEST_CODE): Boolean {
        return try {
            if (Shizuku.isPreV11()) {
                Log.w(TAG, "Shizuku is older than 11 (${Shizuku.getVersion()}): it has no permission for apps, update it")
                return false
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) return true
            Shizuku.requestPermission(requestCode)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "Shizuku permission not requested: Shizuku is not running (${e.javaClass.simpleName})")
            false
        }
    }

    /**
     * Ascolta il permesso dato o negato e l'arrivo del binder di Shizuku (quando lo si avvia). Restituisce la funzione
     * che toglie gli ascoltatori: va chiamata quando la schermata sparisce.
     */
    fun registerListeners(
        onPermissionResult: (Int, Int) -> Unit,
        onBinderReceived: () -> Unit
    ): () -> Unit {
        val permListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            onPermissionResult(requestCode, grantResult)
        }
        val binderListener = Shizuku.OnBinderReceivedListener { onBinderReceived() }
        try {
            Shizuku.addRequestPermissionResultListener(permListener)
            Shizuku.addBinderReceivedListener(binderListener)
        } catch (e: Throwable) {
            Log.e(TAG, "Error registering Shizuku listeners", e)
        }
        val remove: () -> Unit = {
            try {
                Shizuku.removeRequestPermissionResultListener(permListener)
                Shizuku.removeBinderReceivedListener(binderListener)
            } catch (e: Throwable) {
                Log.w(TAG, "Error removing Shizuku listeners", e)
            }
        }
        return remove
    }
}
