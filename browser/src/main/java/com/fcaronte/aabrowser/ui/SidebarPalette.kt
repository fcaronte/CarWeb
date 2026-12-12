// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import androidx.compose.runtime.compositionLocalOf
import com.fcaronte.aabrowser.car.SidebarColors

/** I colori delle sidebar della Main (gli stessi della Wide); li dà MainScreen, che conosce il tema dello schermo. */
internal val LocalSidebarColors = compositionLocalOf { SidebarColors.DARK }
