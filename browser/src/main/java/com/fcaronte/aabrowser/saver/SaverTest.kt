// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import java.util.concurrent.ConcurrentHashMap

/** Il tasto «Prova» delle Impostazioni: accende il salvaschermo di una schermata subito, anche sul telefono. */
object SaverTest {
    // La Main può esserci due volte (sul telefono e in auto): ognuna si registra e risponde solo se è in vista
    private val listeners = ConcurrentHashMap<SaverScreen, MutableList<() -> Boolean>>()

    fun register(screen: SaverScreen, start: () -> Boolean) {
        listeners.getOrPut(screen) { java.util.concurrent.CopyOnWriteArrayList() }.add(start)
    }

    fun unregister(screen: SaverScreen, start: () -> Boolean) { listeners[screen]?.remove(start) }

    /** Falso se quella schermata non è aperta. */
    fun start(screen: SaverScreen): Boolean = listeners[screen].orEmpty().map { it() }.any { it }
}
