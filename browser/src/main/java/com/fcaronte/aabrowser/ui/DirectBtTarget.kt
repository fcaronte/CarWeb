// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import android.view.KeyEvent
import android.view.View
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter

/**
 * Lo schermo della modalità diretta come destinazione del trackpad, del mouse e della tastiera del telefono. Vince sulla CarWeb
 * aperta dentro Android Auto (la contiene: i tocchi le arrivano attraverso Android Auto). Con Android Auto a schermo intero
 * Indietro e Home vanno ai tasti di Android Auto.
 */
class DirectBtTarget(private val decor: () -> View?, isShown: () -> Boolean) : MainBtTarget(decor, isShown, BtCursor.direct) {

    override val priority = 1

    override fun shortcut(shortcut: BtInput.Shortcut): Boolean {
        if (!HeadUnitState.kioskShown) return super.shortcut(shortcut)
        val code = when (shortcut) {
            BtInput.Shortcut.BACK -> KeyEvent.KEYCODE_BACK
            BtInput.Shortcut.HOME -> KeyEvent.KEYCODE_HOME
            else -> return false
        }
        val keys = HeadUnitState.keys ?: return false
        return keys(code, true) && keys(code, false)
    }
}
