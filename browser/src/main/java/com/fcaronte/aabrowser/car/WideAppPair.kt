// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.view.View
import androidx.car.app.CarToast
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Due app del telefono affiancate nella Wide (solo display virtuale di Shizuku: il mirroring ha il solo schermo del telefono).
 * La prima app dello schermo diviso (`virtualApp`, nel pannello laterale: lato e percentuale delle Impostazioni) resta fissa;
 * le app e le pagine aperte dopo vanno nell'altro pannello (`otherApp`, o il browser). Per cambiare quella fissa si esce dallo
 * schermo diviso e si rifà. `appPair` = diviso da «Affianca» anche con l'impostazione spenta.
 * Scorrimento, fling e Indietro vanno all'app toccata per ultima (`otherFocused`).
 */
private const val TAG = "WideAppPair"

/** Le due app davanti, una accanto all'altra. */
internal val WideScreen.twoApps: Boolean get() = virtualApp.isSplit && otherApp.isShown

/** Le pagine non si disegnano sotto un'app a schermo intero né con due app. */
internal val WideScreen.pagesHidden: Boolean get() = virtualApp.isShown && (!virtualApp.isSplit || twoApps)

/** L'app che riceve i gesti senza posizione (scorrimento, fling, Indietro); null se vanno alla pagina. */
internal fun WideScreen.gestureApp(): WideVirtualApp? = when {
    twoApps -> if (otherFocused) otherApp else virtualApp
    else -> virtualApp.takeIf { it.receivesGestures() }
}

/** L'app sotto il punto, con due app affiancate (il tocco la rende quella attiva); null fuori o senza coppia. */
internal fun WideScreen.pairedAppAt(x: Float, y: Float): WideVirtualApp? {
    if (!twoApps) return null
    val app = if (otherApp.contains(x, y)) otherApp else if (virtualApp.contains(x, y)) virtualApp else return null
    otherFocused = app === otherApp
    updateFocusMark()
    return app
}

internal fun WideScreen.createVirtualApp(): WideVirtualApp {
    lateinit var app: WideVirtualApp
    app = WideVirtualApp(carContext, handler, { strings }, object : WideVirtualApp.Callbacks {
        override fun onShownChanged(shown: Boolean) {
            handler.post {
                // Sotto l'app la pagina non serve: nascosta non si disegna. Nello schermo diviso resta accanto all'app.
                // Il tasto in alto a destra cambia (template)
                // Un'app a schermo intero non convive con le due pagine affiancate
                if (shown && pairMode) closePair()
                setPagesVisibility(if (pagesHidden) View.INVISIBLE else View.VISIBLE)
                // La pagina prende il suo pannello accanto all'app (schermo diviso) o torna a tutta l'area libera
                applyVisibleArea()
                invalidate()
            }
        }

        override fun onSplitChanged() {
            handler.post { refreshSplit() }
        }

        override fun onSplitButton(): Boolean {
            if (!appPair && !otherApp.isShown) return false
            handler.post { leaveSplit(app) }
            return true
        }

        override fun onClosedByUser() {
            handler.post {
                // Chiusa quella fissa si esce dallo schermo diviso: se c'è l'altra resta lei
                if (app !== virtualApp) return@post refreshSplit()
                if (otherApp.isShown) makePrimary(otherApp)
                endForcedSplit()
                refreshSplit()
            }
        }

        override fun onSwap() {
            handler.post { swapApps() }
        }

        override fun openAppsPage() {
            handler.post { loadUrl("${LocalPlayer.BASE_URL}apps") }
        }

        override fun message(text: String) {
            handler.post { CarToast.makeText(carContext, text, CarToast.LENGTH_LONG).show() }
        }

        override fun barOnRight(): Boolean = this@createVirtualApp.sidebarOnRight

        override fun onFocusChanged() {
            handler.post { updateFocusMark() }
        }
    })
    return app
}

/** «Affianca» con un'app aperta. False se non si può (mirroring): chi chiama lo dice. */
internal fun WideScreen.toggleAppPair(): Boolean {
    if (appPair || twoApps) {
        endForcedSplit()
        otherApp.hide()
        refreshSplit()
        return true
    }
    if (ShizukuManager.status(carContext) != ShizukuManager.Status.READY) return false
    hideCustomView()
    appPair = true
    virtualApp.forcedSplit = true
    otherApp.forcedSplit = true
    refreshSplit()
    loadUrl("${LocalPlayer.BASE_URL}apps")
    DiagnosticLog.i(TAG, "split with the first app fixed")
    return true
}

/** Con lo schermo diviso un'altra app va accanto a quella fissa. True se se n'è occupata. */
internal fun WideScreen.openBeside(packageName: String, link: String? = null): Boolean {
    if (!virtualApp.isSplit || ShizukuManager.status(carContext) != ShizukuManager.Status.READY) {
        // Senza schermo diviso l'app prende il posto di quella di prima; se era l'altra, la si riprende com'è
        if (packageName == otherApp.packageName) {
            virtualApp.close()
            makePrimary(otherApp)
        }
        return false
    }
    // È già davanti, fissa
    if (packageName == virtualApp.packageName) {
        if (link != null) virtualApp.open(packageName, link)
        return true
    }
    otherApp.fillsPane = true
    otherApp.open(packageName, link)
    otherFocused = true
    refreshSplit()
    DiagnosticLog.i(TAG, "two apps")
    return true
}

/** Due app affiancate: quella fissa e l'altra si scambiano di posto; i gesti restano all'app che li aveva. */
private fun WideScreen.swapApps() {
    if (!twoApps) return
    val focused = gestureApp()
    makePrimary(otherApp)
    otherFocused = focused === otherApp
    applyVisibleArea()
    invalidate()
    DiagnosticLog.i(TAG, "apps swapped")
}

/** Il tasto dello schermo diviso con due app (o da «Affianca»): si esce, [keep] resta a tutto schermo. */
private fun WideScreen.leaveSplit(keep: WideVirtualApp) {
    makePrimary(keep)
    endForcedSplit()
    AppSettings.setVirtualSplitEnabled(carContext, false)
    otherApp.close()
    refreshSplit()
    DiagnosticLog.i(TAG, "split left")
}

private fun WideScreen.endForcedSplit() {
    appPair = false
    otherFocused = false
    virtualApp.forcedSplit = false
    otherApp.forcedSplit = false
}

private fun WideScreen.makePrimary(app: WideVirtualApp) {
    if (app === virtualApp) return
    otherApp = virtualApp
    virtualApp = app
    otherFocused = false
}
