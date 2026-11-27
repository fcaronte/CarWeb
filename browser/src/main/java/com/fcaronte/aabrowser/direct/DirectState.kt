// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import androidx.compose.runtime.mutableStateOf

/** C'è una sessione in modalità diretta in corso (CarWeb è lo schermo dell'auto, senza Android Auto). */
object DirectState {
    val active = mutableStateOf(false)
}
