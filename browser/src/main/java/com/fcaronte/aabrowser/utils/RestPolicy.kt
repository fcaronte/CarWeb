// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

/** Quando le pagine possono andare a riposo ([BackgroundRest]). Senza Android, con test. */
object RestPolicy {
    /**
     * CarWeb serve adesso: in auto (o non si sa ancora), sessione diretta, una schermata visibile o una pagina nostra
     * che suona. Le pagine vanno tenute sveglie, o risvegliate subito.
     */
    fun needed(carConnected: Boolean?, direct: Boolean, visibleScreens: Int, playing: Boolean): Boolean =
        carConnected != false || direct || visibleScreens > 0 || playing

    /** Si può mettere a riposo: non serve, e il telefono non sta usando l'audio (un lettore o una chiamata che non vediamo). */
    fun mayRest(needed: Boolean, audioBusy: Boolean): Boolean = !needed && !audioBusy
}
