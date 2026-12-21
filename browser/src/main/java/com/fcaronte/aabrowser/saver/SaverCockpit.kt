// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import android.content.Context
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Cosa mostra il quadro strumenti (cockpit) quando non c'è un video mandato lì: sempre, anche mentre si usa l'app principale
 * (utente, 21/12/2026: quello schermo lo si usa davvero solo per un video mandato di là). Di serie ora, data e meteo; con la
 * modalità passeggero e la scelta «Anche sul quadro strumenti», il salvaschermo scelto per la Main (foto, video, indirizzo).
 */
object SaverCockpit {
    fun idleUrl(context: Context): String {
        val own = SaverSettings.onCockpit(context) && AppSettings.passengerMode.value &&
            SaverSettings.type(context, SaverScreen.MAIN) != SaverType.OFF
        return if (own) "${LocalPlayer.BASE_URL}saver?screen=main&cockpit=1" else "${LocalPlayer.BASE_URL}saver?mode=clock"
    }
}
