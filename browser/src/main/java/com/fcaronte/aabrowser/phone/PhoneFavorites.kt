// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * I contatti preferiti della pagina Telefono (la stella): nome, numero e codice del contatto per la foto. Stanno solo in questo
 * telefono (fuori da ogni backup: sono dati personali) e non vanno mai nel registro. Non scrive nella rubrica di Android.
 */
object PhoneFavorites {
    const val PREFS = "phone_favorites"
    private const val KEY = "list"
    private const val MAX = 24

    class Favorite(val name: String, val number: String, val contactId: Long)

    private fun key(number: String) = number.filter { it.isDigit() || it == '+' }

    fun list(context: Context): List<Favorite> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(text)
            (0 until array.length()).map { array.getJSONObject(it) }
                .map { Favorite(it.optString("n"), it.optString("p"), it.optLong("c")) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Aggiunge o toglie il contatto (lo stesso numero conta una volta). Dice se ora è tra i preferiti. */
    fun toggle(context: Context, name: String, number: String, contactId: Long, on: Boolean): Boolean {
        val id = key(number)
        if (id.isEmpty()) return false
        val current = list(context).filter { key(it.number) != id }.toMutableList()
        if (on) current.add(0, Favorite(name.take(80), number.take(32), contactId))
        val array = JSONArray()
        current.take(MAX).forEach { array.put(JSONObject().put("n", it.name).put("p", it.number).put("c", it.contactId)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
        return on
    }
}
