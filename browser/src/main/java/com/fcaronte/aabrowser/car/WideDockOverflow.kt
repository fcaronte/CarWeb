// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import com.fcaronte.aabrowser.R

/**
 * La seconda colonna del dock della Wide: i tasti che non ci stanno ([com.fcaronte.aabrowser.settings.DockOverflow]), aperta dal
 * tasto ⋯. Sta sopra la pagina e sopra la barra dell'app del telefono senza spostare niente (il display dell'app non cambia
 * misura) e si chiude con una scelta, un tocco fuori o da sola dopo [AUTO_CLOSE_MS].
 */
private const val AUTO_CLOSE_MS = 7_000L

internal fun WideScreen.buildDockOverflow(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
    orientation = LinearLayout.HORIZONTAL
    setBackgroundColor("#2b2b2b".toColorInt())
    visibility = View.GONE
}

internal fun WideScreen.buildDockMoreButton(ctx: Context): ImageButton = ImageButton(ctx).apply {
    background = null
    scaleType = ImageView.ScaleType.FIT_CENTER
    setImageBitmap(WideDockIcons.more())
    contentDescription = strings.getString(R.string.dock_more)
    setOnClickListener { openDockOverflow() }
}

internal fun WideScreen.isDockOverflowOpen(): Boolean = dockOverflowReference?.isVisible == true

internal fun WideScreen.openDockOverflow() {
    val panel = dockOverflowReference?.takeIf { it.childCount > 0 } ?: return
    panel.visibility = View.VISIBLE
    panel.removeCallbacks(closeDockOverflowLater)
    panel.postDelayed(closeDockOverflowLater, AUTO_CLOSE_MS)
}

internal fun WideScreen.closeDockOverflow() {
    val panel = dockOverflowReference ?: return
    panel.removeCallbacks(closeDockOverflowLater)
    panel.visibility = View.GONE
}

/**
 * Un tocco con la seconda colonna aperta. Vero se è finito qui: dentro la colonna preme il tasto più vicino; fuori (e non
 * sul dock) chiude e basta, per non premere per sbaglio qualcosa nella pagina. Falso se va al dock, che fa la sua parte.
 */
internal fun WideScreen.handleDockOverflowTap(x: Float, y: Float): Boolean {
    val panel = dockOverflowReference ?: return false
    if (!panel.isVisible) return false
    closeDockOverflow()
    if (x >= panel.left && x < panel.right && y >= panel.top && y < panel.bottom) {
        val column = (0 until panel.childCount).map { panel.getChildAt(it) as LinearLayout }
            .firstOrNull { x - panel.left >= it.left && x - panel.left < it.right } ?: return true
        val inColumn = y - panel.top - column.top
        (0 until column.childCount).map { column.getChildAt(it) }
            .minByOrNull { kotlin.math.abs(inColumn - (it.top + it.bottom) / 2f) }
            ?.takeIf { it.isEnabled }?.performClick()
        return true
    }
    val dock = sidebarContainerReference
    if (dock == null || x < dock.left || x >= dock.right) return true
    // Il ⋯ toccato di nuovo: era per richiudere, non per riaprire
    val more = dockMoreButton
    return more != null && more.parent === dock && y >= more.top && y < more.bottom
}

/**
 * Divide i tasti tra il dock e la seconda colonna: i primi [inBar] nel dock (poi il ⋯ se ne restano), gli altri in colonne
 * di [rows]. Tocca le viste solo se la divisione cambia.
 */
internal fun WideScreen.splitDockButtons(dock: LinearLayout, inBar: Int, rows: Int) {
    val buttons = dockButtons.values.toList()
    val rest = buttons.drop(inBar)
    val panel = dockOverflowReference
    val wanted = buttons.take(inBar) +
        listOfNotNull(dockMoreButton.takeIf { rest.isNotEmpty() }) +
        listOfNotNull(dockHideButton)
    val now = (0 until dock.childCount).map { dock.getChildAt(it) }
    val panelNow = panel?.let { p ->
        (0 until p.childCount).map { c -> (p.getChildAt(c) as LinearLayout).childCount }
    }.orEmpty()
    if (now == wanted && panelNow == rest.chunked(rows).map { it.size }) return

    closeDockOverflow()
    panel?.let { p ->
        for (c in 0 until p.childCount) (p.getChildAt(c) as LinearLayout).removeAllViews()
        p.removeAllViews()
    }
    dock.removeAllViews()
    wanted.forEach { (it.parent as? ViewGroup)?.removeView(it); dock.addView(it) }
    if (panel == null) return
    rest.chunked(rows).forEach { chunk ->
        val column = LinearLayout(panel.context).apply { orientation = LinearLayout.VERTICAL }
        chunk.forEach { (it.parent as? ViewGroup)?.removeView(it); column.addView(it) }
        panel.addView(column)
    }
}

/** La seconda colonna accanto al dock, con il fondo all'altezza del ⋯ e tasti grandi come quelli del dock. */
internal fun WideScreen.layoutDockOverflow(
    dockWidthPx: Int, edgeInset: Int, rtl: Boolean, icon: Int, gap: Int, moreBottom: Int
) {
    val panel = dockOverflowReference ?: return
    var rows = 0
    for (c in 0 until panel.childCount) {
        val column = panel.getChildAt(c) as LinearLayout
        column.layoutParams = LinearLayout.LayoutParams(dockWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        rows = maxOf(rows, column.childCount)
        for (i in 0 until column.childCount) {
            val button = column.getChildAt(i)
            button.setPadding(icon / 10, icon / 10, icon / 10, icon / 10)
            button.layoutParams = LinearLayout.LayoutParams(icon, icon).apply {
                bottomMargin = if (i == column.childCount - 1) 0 else gap
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
    }
    val height = rows * icon + (rows - 1).coerceAtLeast(0) * gap + 2 * gap
    panel.setPadding(0, gap, 0, gap)
    panel.layoutParams = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        gravity = Gravity.TOP or (if (rtl) Gravity.RIGHT else Gravity.LEFT)
        topMargin = (moreBottom + gap - height).coerceIn(0, (surfaceHeight - height).coerceAtLeast(0))
        if (rtl) rightMargin = edgeInset + dockWidthPx else leftMargin = edgeInset + dockWidthPx
    }
}
