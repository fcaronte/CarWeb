// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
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
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.FanMenu
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.ui.appColorScheme
import com.fcaronte.aabrowser.utils.DiagnosticLog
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
private const val FAB_BOTTOM_LIFT_DP = 96f   // di default il tasto sta ~1 cm più in alto
private const val FAB_TOUCH_PAD_DP = 8f
private const val FAB_TIMEOUT_MS = 5_000L
private const val FAB_FADE_MS = 350L
private const val FAN_ANIM_MS = 220L
private const val FAN_SCRIM_COLOR = 0x4D000000

private const val FAB_TAG = "WideFab"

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

private fun opaqueColor(color: Int): Int = color or 0xFF000000.toInt()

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
    wideFabOverlay?.findViewWithTag<FrameLayout>("dpad_container")?.let { container ->
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) as? ImageButton ?: continue
            val isOk = child.tag == "dpad_ok"
            child.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(opaqueColor(if (isOk) palette.fabContainer else palette.itemContainer))
            }
            child.setColorFilter(opaqueColor(if (isOk) palette.fabContent else palette.itemContent))
            child.elevation = (if (isOk) 6f else 4f) * surfaceScale()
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
    val baseRightMargin = rightInsetPx() + marginPx
    val baseBottomMargin = bottomPanelPx() + marginPx + liftPx
    val baseCenterX = surfaceWidth - baseRightMargin - sizePx / 2f
    val baseCenterY = surfaceHeight - baseBottomMargin - sizePx / 2f
    val minCenterX = leftInsetPx() + marginPx + sizePx / 2f
    val maxCenterX = surfaceWidth - rightInsetPx() - marginPx - sizePx / 2f
    val minCenterY = marginPx + sizePx / 2f
    val maxCenterY = surfaceHeight - bottomPanelPx() - marginPx - sizePx / 2f
    // Offset X: 0 = default (right edge), positivo = sinistra, negativo = destra (fuori schermo non serve)
    // Offset Y: 0 = default, positivo = su, negativo = giù
    val maxLeftOffset = baseCenterX - minCenterX
    val maxUpOffset = baseCenterY - minCenterY
    val maxDownOffset = maxCenterY - baseCenterY
    val offsetX = AppSettings.wideFabOffsetX.value.coerceIn(0f, maxLeftOffset)
    val offsetY = AppSettings.wideFabOffsetY.value.coerceIn(-maxDownOffset, maxUpOffset)
    if (offsetX != AppSettings.wideFabOffsetX.value || offsetY != AppSettings.wideFabOffsetY.value) {
        AppSettings.setWideFabOffset(root.context, offsetX, offsetY)
    }
    val rightMargin = (baseRightMargin + offsetX).toInt()
    val bottomMargin = (baseBottomMargin + offsetY).toInt()
    val pad = (sizePx * 0.24f).toInt()
    btn.setPadding(pad, pad, pad, pad)
    btn.visibility = if (
        AppSettings.wideHideFabWhenSidebar.value && dockMode && dockVisible && !AppSettings.wideFabMoveMode.value
    ) View.GONE else View.VISIBLE
    btn.layoutParams = FrameLayout.LayoutParams(sizePx, sizePx).apply {
        gravity = Gravity.BOTTOM or Gravity.RIGHT
        this.rightMargin = rightMargin
        this.bottomMargin = bottomMargin
    }
    btn.elevation = 6f * scale

    // Modalità spostamento: compaiono le 4 frecce direzionali attorno al tasto; tocco sul centro (il tasto)
    // salva ed esce, tocco su una freccia sposta di un passo e resta nella modalità.
    layoutWideFabMoveArrows(root, btn)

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

/** In modalità spostamento mostra un D-pad fisso al centro schermo: 4 frecce + OK al centro.
 * Le frecce spostano il FAB di un passo e restano in modalità; OK salva ed esce. */
private fun WideScreen.layoutWideFabMoveArrows(root: FrameLayout, btn: ImageButton) {
    val moveMode = AppSettings.wideFabMoveMode.value
    val ctx = root.context
    val scale = surfaceScale()
    val sizePx = (FAB_SIZE_DP * scale).toInt().coerceAtLeast(1)
    val stepPx = (16f * scale).toInt()
    val dpadBtnSize = sizePx
    val dpadGap = (12f * scale).toInt()
    val dpadOuter = dpadBtnSize * 3 + dpadGap * 2
    val centerX = surfaceWidth / 2
    val centerY = surfaceHeight / 2
    val dpadLeft = centerX - dpadOuter / 2
    val dpadTop = centerY - dpadOuter / 2

    DiagnosticLog.d(FAB_TAG, "layoutWideFabMoveArrows: moveMode=$moveMode dpad=[${dpadLeft},${dpadTop}] size=$dpadOuter")

    if (!moveMode) {
        // nascondi D-pad se già esistente
        for (tag in listOf("dpad_up", "dpad_down", "dpad_left", "dpad_right", "dpad_ok", "dpad_bg")) {
            root.findViewWithTag<View>(tag)?.visibility = View.GONE
        }
        wideFabDpadGeometry = null
        return
    }

    // Salva geometria per hit-test
    wideFabDpadGeometry = DPadGeometry(
        left = dpadLeft,
        top = dpadTop,
        right = dpadLeft + dpadOuter,
        bottom = dpadTop + dpadOuter,
        cell = dpadBtnSize + dpadGap,
        btnSize = dpadBtnSize
    )

    // Scuretto di sfondo dietro il D-pad (tocco fuori = ignora)
    val bgTag = "dpad_bg"
    val bg = root.findViewWithTag<View>(bgTag) ?: View(ctx).apply {
        tag = bgTag
        setBackgroundColor(0x80000000.toInt())
        isClickable = true
        setOnClickListener { /* tap fuori = niente */ }
    }
    bg.visibility = View.VISIBLE
    val bgLp = FrameLayout.LayoutParams(-1, -1)
    if (bg.parent == null) root.addView(bg, bgLp)
    else bg.layoutParams = bgLp

    // Container D-pad (centrato)
    val containerTag = "dpad_container"
    val container = root.findViewWithTag<FrameLayout>(containerTag) ?: FrameLayout(ctx).apply {
        tag = containerTag
    }
    container.visibility = View.VISIBLE
    val cLp = FrameLayout.LayoutParams(dpadOuter, dpadOuter, Gravity.TOP or Gravity.LEFT).apply {
        leftMargin = dpadLeft
        topMargin = dpadTop
    }
    if (container.parent == null) root.addView(container, cLp)
    else container.layoutParams = cLp

    // Posizioni griglia 3x3 all'interno del container
    val cell: Int = dpadBtnSize + dpadGap
    val positions = listOf(
        "dpad_up"    to Pair(cell, 0),
        "dpad_left"  to Pair(0, cell),
        "dpad_ok"    to Pair(cell, cell),
        "dpad_right" to Pair(cell * 2, cell),
        "dpad_down"  to Pair(cell, cell * 2)
    )

    for (entry in positions) {
        val tag = entry.first
        val (lx, ty) = entry.second
        val isOk = tag == "dpad_ok"
        val view = container.findViewWithTag<View>(tag)
        if (isOk) {
            // OK centrale = ImageButton circolare
            val btn = view as? ImageButton ?: ImageButton(ctx).apply {
                setTag(tag)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(android.R.drawable.ic_menu_close_clear_cancel) // X per chiudere/salvare
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(appColorScheme(carContext, carContext.isDarkMode).primaryContainer.toArgb())
                }
                setColorFilter(appColorScheme(carContext, carContext.isDarkMode).onPrimaryContainer.toArgb())
                elevation = 6f * scale
                setOnClickListener {
                    // Salva ed esce
                    val offsetX = AppSettings.wideFabOffsetX.value
                    val offsetY = AppSettings.wideFabOffsetY.value
                    DiagnosticLog.d(FAB_TAG, "D-pad OK: saving offsetX=$offsetX offsetY=$offsetY")
                    AppSettings.setWideFabPosition(ctx, "${surfaceWidth}|${surfaceHeight}|$offsetX|$offsetY")
                    AppSettings.setWideFabMoveMode(ctx, false)
                    layoutWideFab()
                    wakeWideFab()
                }
            }
            container.addViewIfMissing(btn, FrameLayout.LayoutParams(dpadBtnSize, dpadBtnSize, Gravity.TOP or Gravity.LEFT).apply {
                leftMargin = lx
                topMargin = ty
            })
        } else {
            // Freccia
            val arrow = view as? ImageButton ?: ImageButton(ctx).apply {
                setTag(tag)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(when (tag) {
                    "dpad_up" -> WideDockIcons.moveUp()
                    "dpad_down" -> WideDockIcons.moveDown()
                    "dpad_left" -> WideDockIcons.moveLeft()
                    else -> WideDockIcons.moveRight()
                })
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(appColorScheme(carContext, carContext.isDarkMode).surfaceVariant.toArgb())
                }
                setColorFilter(appColorScheme(carContext, carContext.isDarkMode).onSurfaceVariant.toArgb())
                elevation = 4f * scale
                setPadding(0, 0, 0, 0)
                setOnClickListener {
                    when (tag) {
                        "dpad_up" -> AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value, AppSettings.wideFabOffsetY.value + stepPx.toFloat())
                        "dpad_down" -> AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value, AppSettings.wideFabOffsetY.value - stepPx.toFloat())
                        "dpad_left" -> AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value + stepPx.toFloat(), AppSettings.wideFabOffsetY.value)
                        else -> AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value - stepPx.toFloat(), AppSettings.wideFabOffsetY.value)
                    }
                    DiagnosticLog.d(FAB_TAG, "D-pad ${tag}: offsetX=${AppSettings.wideFabOffsetX.value} offsetY=${AppSettings.wideFabOffsetY.value}")
                    layoutWideFab()
                    wakeWideFab()
                }
            }
            container.addViewIfMissing(arrow, FrameLayout.LayoutParams(dpadBtnSize, dpadBtnSize, Gravity.TOP or Gravity.LEFT).apply {
                leftMargin = lx
                topMargin = ty
            })
        }
    }
}

// Helper per aggiungere view al container se non c'è già
private fun FrameLayout.addViewIfMissing(view: View, lp: FrameLayout.LayoutParams) {
    if (view.parent == null) addView(view, lp) else view.layoutParams = lp
}

// Geometria D-pad per hit-test
private data class DPadGeometry(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val cell: Int,
    val btnSize: Int
)

private var wideFabDpadGeometry: DPadGeometry? = null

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
    // In modalità spostamento non si dissolve
    if (!wideFabMenuOpen && !AppSettings.wideFabMoveMode.value) {
        root.postDelayed(fadeWideFabLater, FAB_TIMEOUT_MS)
    }
}

internal fun WideScreen.fadeWideFab() {
    if (wideFabMenuOpen || AppSettings.wideFabMoveMode.value) return
    val btn = wideFabButton ?: return
    btn.animate().cancel()
    btn.animate().alpha(0f).setDuration(FAB_FADE_MS).start()
}

private fun WideScreen.wideFabCenterPx(): Pair<Float, Float> {
    val scale = surfaceScale()
    val sizePx = (FAB_SIZE_DP * scale).toInt().coerceAtLeast(1)
    val marginPx = (FAB_MARGIN_DP * scale).toInt()
    val liftPx = minOf((FAB_BOTTOM_LIFT_DP * scale).toInt(), (surfaceHeight * 0.06f).toInt())
    val baseRightMargin = rightInsetPx() + marginPx
    val baseBottomMargin = bottomPanelPx() + marginPx + liftPx
    val baseX = surfaceWidth - baseRightMargin - sizePx / 2f
    val baseY = surfaceHeight - baseBottomMargin - sizePx / 2f
    return (baseX - AppSettings.wideFabOffsetX.value) to (baseY - AppSettings.wideFabOffsetY.value)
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
    val areaLeft = leftInsetPx().coerceIn(0, surfaceWidth)
    val areaRight = (surfaceWidth - rightInsetPx()).coerceIn(areaLeft, surfaceWidth)
    val areaBottom = (surfaceHeight - bottomPanelPx()).coerceIn(0, surfaceHeight)
    val (surfaceCx, cy) = wideFabCenterPx()
    val cx = (surfaceCx - areaLeft).coerceIn(0f, (areaRight - areaLeft).toFloat())
    val maxX = (areaRight - itemSizePx - marginPx).coerceAtLeast(areaLeft)
    val minX = (areaLeft + marginPx).coerceAtMost(maxX)
    val maxY = (areaBottom - itemSizePx - marginPx).coerceAtLeast(0)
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

    val widthDp = ((areaRight - areaLeft) / scale).coerceAtLeast(1f)
    val heightDp = (areaBottom / scale).coerceAtLeast(1f)
    val fan = FanMenu.fan(cx / scale, cy / scale, widthDp, heightDp)
    val ringSizes = fan.rings(items.size)
    val halfItem = itemSizePx / 2f
    val minCenterX = minX + halfItem
    val maxCenterX = maxX + halfItem
    val minCenterY = minY + halfItem
    val maxCenterY = maxY + halfItem
    val startX = surfaceCx - halfItem
    val startY = cy - itemSizePx / 2f
    val offsets = items.mapIndexed { index, _ ->
        var ring = 0
        var arcIndex = index
        while (ring < ringSizes.lastIndex && arcIndex >= ringSizes[ring]) {
            arcIndex -= ringSizes[ring]
            ring++
        }
        val radiusPx = fan.radii[ring] * scale
        val angleRad = Math.toRadians(fan.angle(arcIndex, ringSizes[ring]).toDouble())
        cos(angleRad).toFloat() * radiusPx to sin(angleRad).toFloat() * radiusPx
    }
    var radiusScale = 1f
    for ((dx, dy) in offsets) {
        if (dx > 0f) radiusScale = min(radiusScale, (maxCenterX - surfaceCx) / dx)
        if (dx < 0f) radiusScale = min(radiusScale, (surfaceCx - minCenterX) / -dx)
        if (dy > 0f) radiusScale = min(radiusScale, (maxCenterY - cy) / dy)
        if (dy < 0f) radiusScale = min(radiusScale, (cy - minCenterY) / -dy)
    }
    radiusScale = radiusScale.coerceIn(0f, 1f)

    items.forEachIndexed { index, item ->
        val (dx, dy) = offsets[index]
        val tx = (surfaceCx + dx * radiusScale - halfItem).coerceIn(minX.toFloat(), maxX.toFloat())
        val ty = (cy + dy * radiusScale - halfItem).coerceIn(minY.toFloat(), maxY.toFloat())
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
 * - Doppio tocco sul tasto (≤1000 ms) entra in modalità spostamento: appare D-pad centrato.
 *   Frecce spostano il FAB; OK al centro salva ed esce.
 */
internal fun WideScreen.handleWideFabTap(x: Float, y: Float): Boolean {
    val root = wideFabOverlay ?: return false
    val btn = wideFabButton ?: return false
    if (!root.isShown) return false
    if (btn.visibility != View.VISIBLE && !AppSettings.wideFabMoveMode.value) return false

    val scale = surfaceScale()
    val pad = FAB_TOUCH_PAD_DP * scale
    val hitMain = x >= btn.left - pad && x <= btn.right + pad && y >= btn.top - pad && y <= btn.bottom + pad

    DiagnosticLog.d(FAB_TAG, "handleWideFabTap: x=$x y=$y hitMain=$hitMain btn=[${btn.left},${btn.top},${btn.right},${btn.bottom}] moveMode=${AppSettings.wideFabMoveMode.value} menuOpen=$wideFabMenuOpen alpha=${btn.alpha}")

    // Se siamo in modalità spostamento D-pad: hit-test manuale contro la geometria D-pad
    if (AppSettings.wideFabMoveMode.value) {
        val enteredAt = AppSettings.wideFabMoveModeEnteredAt.value.toLong()
        if (wideFabFirstTapAt == 0L && enteredAt > 0L && SystemClock.uptimeMillis() - enteredAt < FAB_MOVE_DOUBLE_TAP_MS) {
            wideFabFirstTapAt = enteredAt
            wideFabFirstTapConsumed = true
            DiagnosticLog.d(FAB_TAG, "Move mode: activation tap consumed")
        }
        val geo = wideFabDpadGeometry
        if (geo != null && x >= geo.left && x <= geo.right && y >= geo.top && y <= geo.bottom) {
            // Dentro il D-pad: calcola quale cella 3x3
            val relX = x - geo.left
            val relY = y - geo.top
            val col = (relX / geo.cell).coerceIn(0f, 2f).toInt()
            val row = (relY / geo.cell).coerceIn(0f, 2f).toInt()
            DiagnosticLog.d(FAB_TAG, "D-pad hit: rel=($relX,$relY) cell=($col,$row)")
            when (row * 3 + col) {
                1 -> { // up (row=0, col=1) - muove FAB verso l'alto
                    val ctx = root.context
                    val step = (geo.btnSize * 0.3f).toFloat()
                    AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value, AppSettings.wideFabOffsetY.value + step)
                    layoutWideFab()
                    wakeWideFab()
                }
                3 -> { // left (row=1, col=0) - muove FAB a sinistra
                    val ctx = root.context
                    val step = (geo.btnSize * 0.3f).toFloat()
                    AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value + step, AppSettings.wideFabOffsetY.value)
                    layoutWideFab()
                    wakeWideFab()
                }
                4 -> { // OK centro (row=1, col=1)
                    val ctx = root.context
                    val offsetX = AppSettings.wideFabOffsetX.value
                    val offsetY = AppSettings.wideFabOffsetY.value
                    DiagnosticLog.d(FAB_TAG, "D-pad OK hit: saving offsetX=$offsetX offsetY=$offsetY")
                    AppSettings.setWideFabPosition(ctx, "${surfaceWidth}|${surfaceHeight}|$offsetX|$offsetY")
                    AppSettings.setWideFabMoveMode(ctx, false)
                    layoutWideFab()
                    wakeWideFab()
                }
                5 -> { // right (row=1, col=2) - muove FAB a destra
                    val ctx = root.context
                    val step = (geo.btnSize * 0.3f).toFloat()
                    AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value - step, AppSettings.wideFabOffsetY.value)
                    layoutWideFab()
                    wakeWideFab()
                }
                7 -> { // down (row=2, col=1) - muove FAB in basso
                    val ctx = root.context
                    val step = (geo.btnSize * 0.3f).toFloat()
                    AppSettings.setWideFabOffset(ctx, AppSettings.wideFabOffsetX.value, AppSettings.wideFabOffsetY.value - step)
                    layoutWideFab()
                    wakeWideFab()
                }
            }
            return true
        }
        // Tap fuori dal D-pad: ignora (lo scuretto lo consuma visivamente)
        DiagnosticLog.d(FAB_TAG, "D-pad: tap outside, ignoring")
        return true
    }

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
        // Tap singolo immediato: apre menu o toggle dock
        performWideFabPrimaryAction()
        wakeWideFab()
        return true
    }
    wakeWideFab()
    return false
}

private const val FAB_MOVE_DOUBLE_TAP_MS = 2_500L

internal fun WideScreen.performWideFabPrimaryAction() {
    if (dockMode) {
        toggleDock()
        wakeWideFab()
    } else {
        openWideFabMenu()
    }
}
