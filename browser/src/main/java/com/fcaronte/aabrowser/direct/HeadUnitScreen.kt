// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import kotlin.math.roundToInt

/**
 * Lo schermo che CarWeb dichiara ad Android Auto quando fa da autoradio: il protocollo ha solo poche misure di video, ma
 * un'autoradio può dire quanta parte ne copre ([marginWidth], [marginHeight], metà per lato) e Android Auto disegna solo il
 * resto. Così il riquadro visibile ha la stessa forma della vista che lo mostra, senza bande nere.
 */
data class HeadUnitScreen(
    val videoWidth: Int,
    val videoHeight: Int,
    val marginWidth: Int,
    val marginHeight: Int,
    val dpi: Int,
) {
    val visibleWidth: Int get() = videoWidth - marginWidth
    val visibleHeight: Int get() = videoHeight - marginHeight

    companion object {
        const val DEFAULT_RESOLUTION = "720"
        const val DEFAULT_DPI = 160
        const val MIN_DPI = 100
        const val MAX_DPI = 320
        const val DPI_STEP = 10

        /** Per una vista di [viewWidth] x [viewHeight] pixel, con la [resolution] scelta ("480", "720", "1080"). */
        fun forView(viewWidth: Int, viewHeight: Int, resolution: String, dpi: Int): HeadUnitScreen {
            val aspect = viewWidth.coerceAtLeast(1).toDouble() / viewHeight.coerceAtLeast(1)
            // In piedi il protocollo non ha un 480x800: si parte da 720x1280
            val (width, height) = if (aspect >= 1) {
                when (resolution) {
                    "480" -> 800 to 480
                    "1080" -> 1920 to 1080
                    else -> 1280 to 720
                }
            } else if (resolution == "1080") 1080 to 1920 else 720 to 1280
            var marginWidth = 0
            var marginHeight = 0
            if (aspect > width.toDouble() / height) {
                marginHeight = even(height - (width / aspect).roundToInt())
            } else {
                marginWidth = even(width - (height * aspect).roundToInt())
            }
            return HeadUnitScreen(
                width, height,
                marginWidth.coerceIn(0, width / 2), marginHeight.coerceIn(0, height / 2),
                dpi.coerceIn(MIN_DPI, MAX_DPI),
            )
        }

        private fun even(value: Int): Int = value - value % 2
    }
}
