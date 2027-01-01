// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.widget.LinearLayout
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.lifecycleScope
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.DiagnosticLog
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * I colori delle sidebar (Wide e Main: dock, seconda colonna, barre dell'app del telefono e di Android Auto): chiari o scuri come
 * Android Auto, così stanno con la sua barra e il suo tasto, oppure quelli scelti nelle Impostazioni (utente, 12/12/2026).
 */
internal class SidebarColors(val background: Int, val overflow: Int, val icon: Int, val active: Int) {
    companion object {
        val DARK = SidebarColors(0xFF1E1E1E.toInt(), 0xFF2B2B2B.toInt(), 0xFFFFFFFF.toInt(), 0xFF8AB4F8.toInt())
        val LIGHT = SidebarColors(0xFFF1F3F4.toInt(), 0xFFE3E5E8.toInt(), 0xFF202124.toInt(), 0xFF1A73E8.toInt())

        /** [systemDark]: il tema dello schermo (in auto quello di Android Auto), che vale se il colore non è forzato. */
        fun current(systemDark: Boolean): SidebarColors {
            val dark = if (AppSettings.wideSidebarForceColor.value) AppSettings.wideSidebarDark.value else systemDark
            return if (dark) DARK else LIGHT
        }
    }
}

internal fun WideScreen.sidebarColors(): SidebarColors = SidebarColors.current(carContext.isDarkMode)

/** Le icone sono disegnate in bianco: il colore si dà con il filtro della vista, che resta anche quando cambia l'immagine. */
internal fun WideScreen.applySidebarColors() {
    val colors = sidebarColors()
    sidebarContainerReference?.let { it.setBackgroundColor(colors.background) }
    dockOverflowReference?.setBackgroundColor(colors.overflow)
    dockButtons.values.forEach { it.setColorFilter(colors.icon) }
    dockMoreButton?.setColorFilter(colors.icon)
    dockHideButton?.setColorFilter(colors.icon)
    applyWideFabColors()
    virtualApp.setColors(colors)
    otherApp.setColors(colors)
    navCardListener?.invoke()
}

/** Android Auto passa da chiaro a scuro: la sidebar cambia colore e la home, che ha il tema scritto nella pagina, si ricarica. */
internal fun WideScreen.applyCarTheme(source: String) {
    val dark = carContext.isDarkMode
    DiagnosticLog.i("WideTheme", "$source: car dark mode: $dark (pages drawn with $shownCarDark)")
    applySidebarColors()
    if (dark == shownCarDark) return
    shownCarDark = dark
    listOfNotNull(pageA, pageB).filter { it.url?.startsWith(HomePage.BASE_URL) == true }.forEach { it.reload() }
}

internal fun WideScreen.watchSidebarColors() {
    lifecycleScope.launch {
        snapshotFlow {
            listOf(
                AppSettings.wideSidebarForceColor.value,
                AppSettings.wideSidebarDark.value,
                AppSettings.forceTheme.value,
                AppSettings.themeMode.value,
                AppSettings.dynamicColor.value,
            )
        }.drop(1).collect { applySidebarColors() }
    }
}
