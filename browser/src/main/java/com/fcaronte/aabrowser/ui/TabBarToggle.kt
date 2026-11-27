// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import androidx.compose.runtime.mutableStateOf

/**
 * La barra delle schede della Main nascosta a mano (tasto nella barra laterale di un'app del telefono): serve a dare più spazio
 * all'app. Vale finché non si tocca di nuovo il tasto; non cambia l'impostazione della barra.
 */
object TabBarToggle {
    val hidden = mutableStateOf(false)
}
