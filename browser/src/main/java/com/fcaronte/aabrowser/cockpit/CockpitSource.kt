// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.cockpit

/**
 * Cosa mostra il cockpit (il quadro strumenti): per ora solo l'indirizzo della pagina, `null` = nessuna sorgente
 * (schermata a riposo). Prototipo del 07/12/2026: lo stato vero (titolo, posizione, Interrompi) viene dopo.
 */
object CockpitSource {
    @Volatile
    var url: String? = null
        private set

    private val listeners = mutableSetOf<() -> Unit>()

    fun start(newUrl: String) = set(newUrl)

    fun stop() = set(null)

    @Synchronized
    fun addListener(listener: () -> Unit) { listeners += listener }

    @Synchronized
    fun removeListener(listener: () -> Unit) { listeners -= listener }

    private fun set(value: String?) {
        url = value
        val copy = synchronized(this) { listeners.toList() }
        copy.forEach { it() }
    }
}
