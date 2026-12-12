// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

/**
 * Chi sta suonando verso l'autoradio. Il focus audio è uno solo per tutti i canali: si chiede quando comincia il primo e si
 * rilascia solo quando tace l'ultimo (prima il navigatore che taceva lo rilasciava con la musica ancora in corso, e l'auto
 * restava muta: registro del 12/12/2026). Lo stesso canale può avere per un attimo due sorgenti (cattura ↔ Android Auto).
 */
internal class SoundSources(private val onChange: (Boolean) -> Unit) {
    private val sounding = HashMap<Any, Int>()

    @Synchronized
    fun start(source: Any, kind: Int) {
        val first = sounding.isEmpty()
        sounding[source] = kind
        if (first) onChange(true)
    }

    /** true se su quel canale non suona più nessuno, quindi si può chiudere. */
    @Synchronized
    fun stop(source: Any, kind: Int): Boolean {
        if (sounding.remove(source) != null && sounding.isEmpty()) onChange(false)
        return kind !in sounding.values
    }
}
