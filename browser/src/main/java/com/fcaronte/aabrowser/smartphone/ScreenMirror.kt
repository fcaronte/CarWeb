// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.provider.Settings
import android.view.Display
import android.view.Surface
import android.view.accessibility.AccessibilityManager

/**
 * Permessi di sistema del mirroring senza Shizuku (Altre App): l'Accessibilità per il tocco e "Modifica impostazioni
 * di sistema" per ruota e luminosità. Nessuno dei due è obbligatorio: senza, il mirroring resta di sola visione
 * (tocco dal telefono) e senza ruota/luminosità vere.
 */
object ScreenMirror {

    /** Vero se [ScreenMirrorAccessibilityService] è tra i servizi di Accessibilità attivi dell'utente. */
    fun isAccessibilityEnabled(context: Context): Boolean {
        val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
        val target = ScreenMirrorAccessibilityService::class.java.name
        return manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == context.packageName && it.resolveInfo?.serviceInfo?.name == target }
    }

    /**
     * Apre un'attività di sistema sullo schermo VERO del telefono, mai su quello dell'auto: in modalità diretta la Main
     * gira su un display virtuale nostro (quello che manda il video all'autoradio), e avviare un'attività dal suo
     * contesto senza dirlo la manderebbe lì — Android lo rifiuta (`SecurityException: … with launchDisplayId=…`,
     * crash certo: successo all'utente il 29/11/2026 toccando un'app di Altre App mentre era sullo schermo dell'auto
     * in modalità diretta). Il display di serie è sempre permesso, qualunque sia il display del contesto chiamante.
     */
    private fun startOnPhoneDisplay(context: Context, intent: Intent) {
        context.startActivity(
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
        )
    }

    fun openAccessibilitySettings(context: Context) {
        startOnPhoneDisplay(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    // Una richiesta di consenso è già partita e non ha ancora avuto risposta: ne basta una (vedi requestMirroring).
    @Volatile
    private var mirrorRequestPending = false

    /**
     * Chiede (o riusa) la condivisione dello schermo per il mirroring: se una sessione diretta ce l'ha già
     * ([com.fcaronte.aabrowser.direct.ProjectionAudio.isActive]), non chiede nulla — chi chiama può usarla subito.
     * Altrimenti apre la richiesta di consenso (vale anche con Android Auto classico, non solo in modalità diretta).
     * **Una richiesta già in attesa di risposta ne blocca una seconda**: `DirectProjectionActivity` non ha
     * `launchMode="singleTask"` (`taskAffinity=""`), quindi un'altra richiesta prima che l'utente risponda a quella
     * aperta (per esempio aprendo due app di Altre App di fila, col telefono non controllato subito) ne crea una
     * SECONDA istanza, che chiede un SECONDO `MediaProjection` al sistema sullo stesso processo: quando Android
     * risponde a entrambe, la seconda proiezione sostituisce la prima dentro `ProjectionAudio` prima che la prima
     * abbia mai attaccato una superficie, e il tentativo successivo di `createVirtualDisplay` su quella rimasta
     * orfana (o comunque già usata) viene rifiutato da Android ("multiple captures"), che poi chiude la condivisione
     * da solo — da cui "niente doppia richiesta ma devo chiudere e riaprire per vedere l'app" (utente, 07/12/2026).
     */
    fun requestMirroring(context: Context) {
        if (com.fcaronte.aabrowser.direct.ProjectionAudio.isActive() || mirrorRequestPending) return
        mirrorRequestPending = true
        try {
            startOnPhoneDisplay(
                context,
                Intent(context, com.fcaronte.aabrowser.direct.DirectProjectionActivity::class.java)
                    .putExtra(com.fcaronte.aabrowser.direct.DirectProjectionActivity.EXTRA_MIRROR, true)
            )
        } catch (error: Exception) {
            // Mai bloccata per sempre: senza l'attività aperta non arriverà mai una risposta che la liberi
            mirrorRequestPending = false
        }
    }

    /** La richiesta ha avuto risposta (concessa o rifiutata): una nuova può partire. */
    fun mirrorRequestResolved() {
        mirrorRequestPending = false
    }

    /**
     * Apre per davvero [packageName] sul telefono (un intent normale, nessun display virtuale: il mirroring specchia
     * tutto lo schermo, non una sola app). Senza, lo schermo del telefono resta su CarWeb stessa, e il mirroring la
     * specchia (CarWeb dentro CarWeb, spesso nero: segnalato dall'utente, 29/11/2026 — mancava proprio questo passo).
     * Vero se l'app si apre.
     */
    fun launchAppOnPhone(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        startOnPhoneDisplay(context, intent)
        return true
    }

    // Il display virtuale del mirroring: UNO SOLO per tutta la vita del permesso (MediaProjection.createVirtualDisplay
    // si può chiamare una volta sola per consenso, mai una seconda), condiviso da qualunque scheda di Altre App lo
    // usi, una alla volta: aprire o chiudere una scheda non lo tocca, così il permesso dato una volta vale per
    // tutte le app che si aprono dopo, senza richiederlo di nuovo (richiesta dell'utente, 29/11/2026)
    @Volatile
    private var mirrorSession: ScreenMirrorSession? = null

    /** La scheda ha una superficie (nuova o la stessa di prima): la dà al display condiviso, creandolo la prima volta. */
    fun attachMirror(surface: Surface, widthPx: Int, heightPx: Int, dpi: Int): Boolean {
        val session = mirrorSession ?: ScreenMirrorSession(widthPx, heightPx, dpi).also { mirrorSession = it }
        return session.attach(surface)
    }

    /**
     * Misure e densità del pannello VERO del telefono (`Display.Mode.physicalWidth/Height`: fisse, mai scambiate
     * dalla rotazione logica, a differenza di `DisplayMetrics.widthPixels/heightPixels`), nell'orientamento che
     * [rotation] chiede. Mai `context.resources.displayMetrics` da solo: in auto (modalità diretta o Android Auto
     * classico) la Main gira su un display virtuale nostro, e quelle misure sarebbero quelle DI QUELLO, non del
     * telefono — causa vera del tocco "scalibrato" segnalato dall'utente il 29/11/2026 (il mirroring veniva creato
     * e il tocco mappato sulle misure dello schermo dell'AUTO, non del telefono). Null se il display di serie non si
     * raggiunge.
     */
    fun mirrorSizeFor(context: Context, rotation: Int): Triple<Int, Int, Int>? {
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return null
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val mode = display.mode ?: return null
        val dpi = runCatching { context.createDisplayContext(display).resources.displayMetrics.densityDpi }.getOrDefault(160)
        val (w, h) = mode.physicalWidth to mode.physicalHeight
        return if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) Triple(h, w, dpi) else Triple(w, h, dpi)
    }

    /** La scheda non ha più una superficie (chiusa, nascosta): il display condiviso resta, pronto per un'altra scheda. */
    fun detachMirror() {
        mirrorSession?.detach()
    }

    /**
     * Ridimensiona il display condiviso del mirroring già creato, per «Forza lo stretch» (riempire il pannello
     * deformando l'immagine, invece delle proporzioni vere del telefono) e per tornare a quelle quando si spegne.
     * Mai un nuovo `createVirtualDisplay`: come [forceRotation], solo [ScreenMirrorSession.resize] sul display che
     * c'è già. Senza, la `TextureView` risultava "allargata per un istante e poi di nuovo proporzionata, con lo
     * spazio nero spostato da un lato" (segnalato dall'utente, 07/12/2026): cambiare solo le dimensioni della vista
     * non basta, perché il display condiviso continuava a mandare i fotogrammi nelle proporzioni vere del telefono.
     */
    fun resizeMirror(widthPx: Int, heightPx: Int, dpi: Int): Boolean = mirrorSession?.resize(widthPx, heightPx, dpi) ?: false

    /**
     * Il mirroring non serve più per davvero (tasto «Ferma il mirroring» della notifica, o il sistema che toglie da
     * solo la condivisione): chiamata SOLO da [ScreenMirrorService.onDestroy], non quando si chiude una singola
     * scheda di Altre App (altrimenti il permesso andrebbe richiesto a ogni app, segnalato dall'utente). Libera il
     * display condiviso e ridà luminosità e rotazione di prima, se le avevamo cambiate noi.
     */
    fun onMirroringStopped(context: Context) {
        mirrorSession?.stop()
        mirrorSession = null
        mirrorRequestPending = false
        ScreenMirrorDimOverlay.stop(context)
        restoreBrightness(context)
        restoreRotation(context)
    }

    /** Chiede all'utente di fermare per davvero il mirroring (tasto Ferma della barra, se mai serve): niente senza la notifica. */
    fun stopMirroring(context: Context) {
        ScreenMirrorService.stop(context)
    }

    /** Vero se l'app può scrivere le impostazioni di sistema (ruota, luminosità). */
    fun canWriteSystemSettings(context: Context): Boolean = Settings.System.canWrite(context)

    fun openWriteSettingsPermission(context: Context) {
        startOnPhoneDisplay(context, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
    }

    // La rotazione (automatica o bloccata, e a quale valore era bloccata) di prima del primo cambio nostro in questa
    // sessione di mirroring, per ridarla esattamente com'era (mai per forza "automatica": l'utente potrebbe averla
    // già bloccata lui, richiesta dell'utente 29/11/2026: «leggere il valore impostato dall'utente prima di avviare
    // il mirroring»); null = non l'abbiamo ancora toccata
    @Volatile private var savedAutoRotation: Int? = null
    @Volatile private var savedUserRotation: Int? = null

    /**
     * Forza la rotazione vera del telefono a [rotation] (`Surface.ROTATION_0` verticale o `Surface.ROTATION_90`
     * orizzontale: il mirroring usa solo queste due, mai i 4 giri), spegnendo la rotazione automatica: la stessa
     * strada delle app "Controllo rotazione". Al primo cambio di questa sessione legge e ricorda com'era prima
     * (automatica o bloccata, e a quale valore), per [restoreRotation]. Ridimensiona anche il display del mirroring
     * già creato ([resize] di `VirtualDisplay`, mai un nuovo `createVirtualDisplay`), così il telo resta delle stesse
     * misure vere del telefono nel nuovo orientamento (altrimenti il tocco si scalibra: il display avrebbe ancora le
     * misure di prima). Richiede [canWriteSystemSettings]. Vero se la rotazione è applicata (il resize, se fallisce,
     * resta nel log).
     */
    fun forceRotation(context: Context, rotation: Int): Boolean {
        if (!canWriteSystemSettings(context)) return false
        return try {
            val resolver = context.contentResolver
            if (savedAutoRotation == null) {
                savedAutoRotation = runCatching { Settings.System.getInt(resolver, Settings.System.ACCELEROMETER_ROTATION) }.getOrDefault(1)
                savedUserRotation = runCatching { Settings.System.getInt(resolver, Settings.System.USER_ROTATION) }.getOrDefault(Surface.ROTATION_0)
            }
            Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, 0)
            Settings.System.putInt(resolver, Settings.System.USER_ROTATION, rotation)
            mirrorSizeFor(context, rotation)?.let { (w, h, dpi) -> mirrorSession?.resize(w, h, dpi) }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Ridà la rotazione di prima del mirroring (automatica, o bloccata al valore che l'utente aveva scelto lui). */
    fun restoreRotation(context: Context) {
        val auto = savedAutoRotation
        val value = savedUserRotation
        savedAutoRotation = null
        savedUserRotation = null
        if (auto == null || !canWriteSystemSettings(context)) return
        runCatching {
            val resolver = context.contentResolver
            Settings.System.putInt(resolver, Settings.System.ACCELEROMETER_ROTATION, auto)
            if (auto == 0 && value != null) Settings.System.putInt(resolver, Settings.System.USER_ROTATION, value)
        }
    }

    // La luminosità (e la modalità automatica/manuale) di prima del primo cambio nostro, per ridarla a fine
    // mirroring; null = non l'abbiamo ancora toccata in questa sessione
    @Volatile private var savedBrightness: Int? = null
    @Volatile private var savedBrightnessMode: Int? = null

    /**
     * Luminosità vera del telefono, 1-100% (mai 0: su alcuni telefoni dava problemi). Richiede
     * [canWriteSystemSettings]. Vero se applicata.
     */
    fun setBrightnessPercent(context: Context, percent: Int): Boolean {
        if (!canWriteSystemSettings(context)) return false
        return try {
            val resolver = context.contentResolver
            if (savedBrightness == null) {
                savedBrightnessMode = runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE) }
                    .getOrDefault(Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                savedBrightness = runCatching { Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            val value = (255 * percent.coerceIn(1, 100) / 100).coerceIn(1, 255)
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Luminosità attuale del telefono, 1-100% (per i tasti +/- della barra, letta prima di cambiarla). */
    fun brightnessPercent(context: Context): Int = try {
        val value = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        (value * 100 / 255).coerceIn(1, 100)
    } catch (_: Exception) {
        50
    }

    /** Ridà la luminosità (e la modalità automatica/manuale) di prima, se l'avevamo cambiata noi in questa sessione. */
    fun restoreBrightness(context: Context) {
        val value = savedBrightness
        val mode = savedBrightnessMode
        savedBrightness = null
        savedBrightnessMode = null
        if (value == null || !canWriteSystemSettings(context)) return
        runCatching {
            val resolver = context.contentResolver
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, value)
            mode?.let { Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, it) }
        }
    }
}
