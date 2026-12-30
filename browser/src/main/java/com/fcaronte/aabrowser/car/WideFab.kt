// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import androidx.compose.ui.graphics.toArgb
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.settings.FanMenu
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.ui.appColorScheme
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Tasto rotondo in basso a destra della Wide, con la stessa logica e lo stesso tema (`appColorScheme`) della Main:
 * - in modalità sidebar (`dockMode = true`): mostra e nasconde la sidebar (e la barra dell'app del telefono);
 * - con la sidebar disattivata (`dockMode = false`): apre il menu completo a ventaglio ([FanMenu]), con il tasto
 *   per riattivarla.
 * In entrambi i casi sfuma dopo [FAB_TIMEOUT_MS] di inattività (resta fermo mentre il ventaglio è aperto) e torna
 * visibile al primo gesto sullo schermo.
 */
private const val FAB_SIZE_DP = 58f
private const val FAN_ITEM_SIZE_DP = 46f
private const val FAB_MARGIN_DP = 16f
private const val FAB_BOTTOM_LIFT_DP = 32f
private const val FAB_TOUCH_PAD_DP = 8f
private const val FAB_TIMEOUT_MS = 5_000L
private const val FAB_FADE_MS = 350L
private const val FAN_ANIM_MS = 220L
private const val FAN_SCRIM_COLOR = 0x4D000000

internal class WideFabItem(
    val button: ImageButton,
    val action: () -> Unit,
    val enabled: Boolean,
    var targetX: Float = 0f,
    var targetY: Float = 0f,
)

private data class WideFabPalette(
    val fabContainer: Int,
    val fabContent: Int,
    val itemContainer: Int,
    val itemContent: Int,
)

private fun WideScreen.wideFabPalette(): WideFabPalette {
    val scheme = appColorScheme(carContext, carContext.isDarkMode)
    return WideFabPalette(
        fabContainer = scheme.primaryContainer.toArgb(),
        fabContent = scheme.onPrimaryContainer.toArgb(),
        itemContainer = scheme.surfaceVariant.toArgb(),
        itemContent = scheme.onSurfaceVariant.toArgb(),
    )
}

internal fun WideScreen.buildWideFabOverlay(ctx: Context): FrameLayout {
    val root = FrameLayout(ctx).apply {
        visibility = View.VISIBLE
        isClickable = false
        isFocusable = false
    }
    val scrim = View(ctx).apply {
        setBackgroundColor(FAN_SCRIM_COLOR)
        alpha = 0f
        visibility = View.GONE
        isClickable = false
        isFocusable = false
    }
    val fanLayer = FrameLayout(ctx).apply {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
    }
    val mainButton = ImageButton(ctx).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = strings.getString(R.string.menu_button)
        setOnClickListener {
            if (dockMode) {
                toggleDock()
                wakeWideFab()
            } else if (wideFabMenuOpen) {
                closeWideFabMenu()
            } else {
                openWideFabMenu()
            }
        }
    }
    root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
    root.addView(fanLayer, FrameLayout.LayoutParams(-1, -1))
    root.addView(mainButton, FrameLayout.LayoutParams(0, 0))
    wideFabOverlay = root
    wideFabScrim = scrim
    wideFabFanLayer = fanLayer
    wideFabButton = mainButton
    updateWideFabIcon()
    applyWideFabColors()
    return root
}

internal fun WideScreen.updateWideFabIcon() {
    val btn = wideFabButton ?: return
    val icon = when {
        wideFabMenuOpen -> WideDockIcons.close()
        dockMode && dockVisible -> WideDockIcons.hideSidebar()
        else -> WideDockIcons.menu()
    }
    btn.setImageBitmap(icon)
}

internal fun WideScreen.applyWideFabColors() {
    val palette = wideFabPalette()
    wideFabButton?.let { btn ->
        btn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.fabContainer)
        }
        btn.setColorFilter(palette.fabContent)
        btn.elevation = 6f * surfaceScale()
    }
    wideFabFanLayer?.let { layer ->
        for (i in 0 until layer.childCount) {
            val child = layer.getChildAt(i) as? ImageButton ?: continue
            child.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.itemContainer)
            }
            child.setColorFilter(palette.itemContent)
            child.elevation = 4f * surfaceScale()
        }
    }
}

/** Posiziona il tasto rotondo in basso a destra, aggiorna icona e stato del timeout. */
internal fun WideScreen.layoutWideFab() {
    val root = wideFabOverlay ?: return
    val btn = wideFabButton ?: return
    val scale = surfaceScale()
    val sizePx = (FAB_SIZE_DP * scale).toInt().coerceAtLeast(1)
    val marginPx = (FAB_MARGIN_DP * scale).toInt()
    val liftPx = minOf((FAB_BOTTOM_LIFT_DP * scale).toInt(), (surfaceHeight * 0.06f).toInt())
    val rightMargin = rightInsetPx() + marginPx
    val bottomMargin = bottomPanelPx() + marginPx + liftPx
    val pad = (sizePx * 0.24f).toInt()
    btn.setPadding(pad, pad, pad, pad)
    btn.layoutParams = FrameLayout.LayoutParams(sizePx, sizePx).apply {
        gravity = Gravity.BOTTOM or Gravity.RIGHT
        this.rightMargin = rightMargin
        this.bottomMargin = bottomMargin
    }
    btn.elevation = 6f * scale

    if (dockMode && wideFabMenuOpen) {
        closeWideFabMenu(animate = false)
    }
    root.visibility = View.VISIBLE
    updateWideFabIcon()
    if (wideFabMenuOpen) {
        layoutWideFabItems(root.context, openImmediately = true)
    }
    if (!wideFabVisibleState) {
        wideFabVisibleState = true
        wakeWideFab()
    }
}

/** Riporta il tasto rotondo in vista e riavvia il timeout di dissolvenza. */
internal fun WideScreen.wakeWideFab() {
    if (isPageCovered()) return
    val root = wideFabOverlay ?: return
    val btn = wideFabButton ?: return
    if (root.visibility != View.VISIBLE) root.visibility = View.VISIBLE
    root.removeCallbacks(fadeWideFabLater)
    btn.animate().cancel()
    if (btn.alpha < 1f) {
        btn.animate().alpha(1f).setDuration(180L).start()
    }
    if (!wideFabMenuOpen) {
        root.postDelayed(fadeWideFabLater, FAB_TIMEOUT_MS)
    }
}

internal fun WideScreen.fadeWideFab() {
    if (wideFabMenuOpen) return
    val btn = wideFabButton ?: return
    btn.animate().cancel()
    btn.animate().alpha(0f).setDuration(FAB_FADE_MS).start()
}

private fun WideScreen.wideFabCenterPx(): Pair<Float, Float> {
    val scale = surfaceScale()
    val sizePx = (FAB_SIZE_DP * scale).toInt().coerceAtLeast(1)
    val marginPx = (FAB_MARGIN_DP * scale).toInt()
    val liftPx = minOf((FAB_BOTTOM_LIFT_DP * scale).toInt(), (surfaceHeight * 0.06f).toInt())
    val rightMargin = rightInsetPx() + marginPx
    val bottomMargin = bottomPanelPx() + marginPx + liftPx
    val cx = surfaceWidth - rightMargin - sizePx / 2f
    val cy = surfaceHeight - bottomMargin - sizePx / 2f
    return cx to cy
}

private data class ItemSpec(
    val bitmap: android.graphics.Bitmap,
    val labelRes: Int,
    val enabled: Boolean,
    val alpha: Float,
)

private fun WideScreen.buildWideFabItems(ctx: Context): List<WideFabItem> {
    val palette = wideFabPalette()
    val scale = surfaceScale()
    val itemSizePx = (FAN_ITEM_SIZE_DP * scale).toInt().coerceAtLeast(1)
    val pad = (itemSizePx * 0.23f).toInt()
    val url = webView?.url ?: lastUrl
    val site = currentAdBlockSite()
    val webPage = site != null

    fun makeButton(
        bitmap: android.graphics.Bitmap,
        labelRes: Int,
        enabled: Boolean,
        alpha: Float = if (enabled) 1f else WideScreen.DOCK_DISABLED_ALPHA,
    ): ImageButton = ImageButton(ctx).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageBitmap(bitmap)
        setPadding(pad, pad, pad, pad)
        contentDescription = strings.getString(labelRes)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(palette.itemContainer)
        }
        setColorFilter(palette.itemContent)
        elevation = 4f * scale
        isEnabled = enabled
        this.alpha = alpha
    }

    val items = ArrayList<WideFabItem>()
    for (action in dockActions()) {
        val (bitmap, labelRes, enabled, alpha) = when (action) {
            SidebarAction.ADBLOCK -> {
                val whitelisted = site != null && AdBlockHost.isWhitelisted(site)
                ItemSpec(WideDockIcons.bitmap(action, whitelisted), action.labelRes, webPage, if (webPage) 1f else WideScreen.DOCK_DISABLED_ALPHA)
            }
            SidebarAction.DESKTOP -> {
                val on = desktopModeEnabled(url)
                val canToggle = desktopModeToggleEnabled(url)
                ItemSpec(
                    WideDockIcons.bitmap(action, on),
                    desktopModeActionLabel(on, canToggle),
                    true,
                    if (canToggle) 1f else WideScreen.DOCK_DISABLED_ALPHA
                )
            }
            SidebarAction.FAVORITE, SidebarAction.SHARE -> {
                ItemSpec(WideDockIcons.bitmap(action), action.labelRes, webPage, if (webPage) 1f else WideScreen.DOCK_DISABLED_ALPHA)
            }
            else -> ItemSpec(WideDockIcons.bitmap(action), action.labelRes, true, 1f)
        }
        items.add(
            WideFabItem(
                button = makeButton(bitmap, labelRes, enabled, alpha),
                action = { performDockAction(action) },
                enabled = enabled,
            )
        )
    }
    // Nell'anello interno (come nella Main): riattiva la sidebar in modalità dock
    val insertIndex = 1.coerceAtMost(items.size)
    items.add(
        insertIndex,
        WideFabItem(
            button = makeButton(WideDockIcons.showSidebar(), R.string.main_dock_label, enabled = true),
            action = { enableDockMode() },
            enabled = true,
        )
    )
    return items
}

private fun WideScreen.layoutWideFabItems(ctx: Context, openImmediately: Boolean) {
    val fanLayer = wideFabFanLayer ?: return
    val scale = surfaceScale()
    val itemSizePx = (FAN_ITEM_SIZE_DP * scale).toInt().coerceAtLeast(1)
    val marginPx = (8f * scale).toInt()
    val (cx, cy) = wideFabCenterPx()
    val maxX = (surfaceWidth - rightInsetPx() - itemSizePx - marginPx).coerceAtLeast(0)
    val minX = (leftInsetPx() + marginPx).coerceAtMost(maxX)
    val maxY = (surfaceHeight - bottomPanelPx() - itemSizePx - marginPx).coerceAtLeast(0)
    val minY = marginPx.coerceAtMost(maxY)

    val items = if (openImmediately && wideFabItems.isNotEmpty()) {
        wideFabItems
    } else {
        fanLayer.removeAllViews()
        buildWideFabItems(ctx).also { built ->
            wideFabItems = built
            built.forEach { item ->
                fanLayer.addView(item.button, FrameLayout.LayoutParams(itemSizePx, itemSizePx, Gravity.TOP or Gravity.LEFT))
            }
        }
    }
    if (items.isEmpty()) return

    val widthDp = (surfaceWidth / scale).coerceAtLeast(1f)
    val heightDp = ((surfaceHeight - bottomPanelPx()) / scale).coerceAtLeast(1f)
    val fan = FanMenu.fan(cx / scale, cy / scale, widthDp, heightDp)
    val ringSizes = fan.rings(items.size)
    val availH = cy - minY - itemSizePx / 2f
    val availW = cx - minX - itemSizePx / 2f
    val maxRadiusPx = fan.radii.last() * scale
    val radiusScale = if (maxRadiusPx > 0f) min(1f, min(availH, availW).coerceAtLeast(1f) / maxRadiusPx).coerceAtLeast(0.55f) else 1f

    val startX = cx - itemSizePx / 2f
    val startY = cy - itemSizePx / 2f

    items.forEachIndexed { index, item ->
        var ring = 0
        var arcIndex = index
        while (ring < ringSizes.lastIndex && arcIndex >= ringSizes[ring]) {
            arcIndex -= ringSizes[ring]
            ring++
        }
        val radiusPx = fan.radii[ring] * scale * radiusScale
        val angleRad = Math.toRadians(fan.angle(arcIndex, ringSizes[ring]).toDouble())
        val tx = (cx + cos(angleRad).toFloat() * radiusPx - itemSizePx / 2f).coerceIn(minX.toFloat(), maxX.toFloat())
        val ty = (cy + sin(angleRad).toFloat() * radiusPx - itemSizePx / 2f).coerceIn(minY.toFloat(), maxY.toFloat())
        item.targetX = tx
        item.targetY = ty

        item.button.animate().cancel()
        if (openImmediately) {
            item.button.translationX = tx
            item.button.translationY = ty
            item.button.alpha = if (item.enabled) 1f else WideScreen.DOCK_DISABLED_ALPHA
            item.button.scaleX = 1f
            item.button.scaleY = 1f
        } else {
            item.button.translationX = startX
            item.button.translationY = startY
            item.button.alpha = 0f
            item.button.scaleX = 0.5f
            item.button.scaleY = 0.5f
            item.button.animate()
                .translationX(tx)
                .translationY(ty)
                .alpha(if (item.enabled) 1f else WideScreen.DOCK_DISABLED_ALPHA)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(FAN_ANIM_MS)
                .setInterpolator(OvershootInterpolator(1.2f))
                .start()
        }
    }
}

internal fun WideScreen.openWideFabMenu() {
    if (dockMode || wideFabMenuOpen) return
    val root = wideFabOverlay ?: return
    val scrim = wideFabScrim ?: return
    val fanLayer = wideFabFanLayer ?: return
    val btn = wideFabButton ?: return

    wideFabMenuOpen = true
    closeWideFabOnBack.isEnabled = true
    root.removeCallbacks(fadeWideFabLater)
    btn.animate().cancel()
    btn.alpha = 1f
    updateWideFabIcon()

    scrim.visibility = View.VISIBLE
    scrim.animate().cancel()
    scrim.animate().alpha(1f).setDuration(180L).start()

    fanLayer.visibility = View.VISIBLE
    layoutWideFabItems(root.context, openImmediately = false)
}

internal fun WideScreen.closeWideFabMenu(animate: Boolean = true): Boolean {
    if (!wideFabMenuOpen) return false
    wideFabMenuOpen = false
    closeWideFabOnBack.isEnabled = false

    val scrim = wideFabScrim
    val fanLayer = wideFabFanLayer
    updateWideFabIcon()

    if (!animate) {
        scrim?.animate()?.cancel()
        scrim?.alpha = 0f
        scrim?.visibility = View.GONE
        fanLayer?.removeAllViews()
        fanLayer?.visibility = View.GONE
        wideFabItems = emptyList()
        return true
    }

    scrim?.animate()?.cancel()
    scrim?.animate()?.alpha(0f)?.setDuration(160L)?.withEndAction {
        if (!wideFabMenuOpen) scrim.visibility = View.GONE
    }?.start()

    val (cx, cy) = wideFabCenterPx()
    val itemSizePx = (FAN_ITEM_SIZE_DP * surfaceScale()).toInt().coerceAtLeast(1)
    val startX = cx - itemSizePx / 2f
    val startY = cy - itemSizePx / 2f
    val currentItems = wideFabItems
    currentItems.forEachIndexed { idx, item ->
        item.button.animate().cancel()
        val anim = item.button.animate()
            .translationX(startX)
            .translationY(startY)
            .alpha(0f)
            .scaleX(0.5f)
            .scaleY(0.5f)
            .setDuration(150L)
            .setInterpolator(AccelerateInterpolator())
        if (idx == currentItems.lastIndex) {
            anim.withEndAction {
                if (!wideFabMenuOpen) {
                    fanLayer?.removeAllViews()
                    fanLayer?.visibility = View.GONE
                    wideFabItems = emptyList()
                }
            }
        }
        anim.start()
    }
    if (currentItems.isEmpty()) {
        fanLayer?.visibility = View.GONE
    }
    wakeWideFab()
    return true
}

/**
 * Gestisce i tocchi provenienti da `SurfaceCallback.onClick`:
 * - a ventaglio aperto: tocco su un tasto = esegue e chiude; fuori o sul tasto × = chiude e basta;
 * - a ventaglio chiuso: tocco sul tasto rotondo visibile = in modalità sidebar apre/chiude la sidebar, altrimenti
 *   apre il ventaglio; se in dissolvenza o altrove, lo risveglia lasciando passare il tocco alla pagina.
 */
internal fun WideScreen.handleWideFabTap(x: Float, y: Float): Boolean {
    val root = wideFabOverlay ?: return false
    val btn = wideFabButton ?: return false
    if (!root.isShown) return false

    val scale = surfaceScale()
    val pad = FAB_TOUCH_PAD_DP * scale
    val hitMain = x >= btn.left - pad && x <= btn.right + pad && y >= btn.top - pad && y <= btn.bottom + pad

    if (wideFabMenuOpen) {
        if (hitMain) {
            closeWideFabMenu()
            return true
        }
        val itemSizePx = (FAN_ITEM_SIZE_DP * scale).toInt().coerceAtLeast(1)
        val items = wideFabItems
        val hit = items.minByOrNull { item ->
            val ix = item.targetX + itemSizePx / 2f
            val iy = item.targetY + itemSizePx / 2f
            val dx = x - ix
            val dy = y - iy
            dx * dx + dy * dy
        }?.takeIf { item ->
            val ix = item.targetX + itemSizePx / 2f
            val iy = item.targetY + itemSizePx / 2f
            val half = itemSizePx / 2f + pad
            abs(x - ix) <= half && abs(y - iy) <= half
        }
        if (hit != null) {
            closeWideFabMenu(animate = false)
            if (hit.enabled) hit.action()
            wakeWideFab()
            return true
        }
        closeWideFabMenu()
        return true
    }

    if (hitMain && btn.alpha > 0.1f) {
        if (dockMode) {
            toggleDock()
            wakeWideFab()
        } else {
            openWideFabMenu()
        }
        return true
    }
    wakeWideFab()
    return false
}
