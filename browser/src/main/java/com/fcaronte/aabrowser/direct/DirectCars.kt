// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Context
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Le autoradio ricordate dalla modalità diretta wireless, come fa Android Auto: un'auto accoppiata in Bluetooth che offre il
 * servizio wireless di Android Auto si collega da sola alla prima volta (se «riconosci da sola» è acceso) e poi si ricorda;
 * quella scelta a mano nelle Impostazioni vale sempre. Un'auto dimenticata non si ricorda più da sola (resta in «ignorate»)
 * finché non la si sceglie di nuovo a mano.
 */
object DirectCars {
    data class Car(val address: String, val name: String)

    /** L'auto che il Bluetooth ha appena visto collegarsi: la schermata aperta dalla shell la legge da qui (stesso processo). */
    @Volatile private var pendingAddress: String? = null
    @Volatile private var pendingAt = 0L

    fun setPending(address: String) { pendingAddress = address; pendingAt = android.os.SystemClock.elapsedRealtime() }

    /** Quale auto collegare ora: quella appena vista dal Bluetooth, altrimenti la scelta a mano, altrimenti la prima ricordata. */
    fun target(): String? {
        val fresh = pendingAddress?.takeIf { android.os.SystemClock.elapsedRealtime() - pendingAt < 60_000 }
        pendingAddress = null
        return fresh
            ?: AppSettings.directWirelessDevice.value.takeIf { it.isNotEmpty() }
            ?: known().firstOrNull()?.address
    }

    fun known(): List<Car> = parse(AppSettings.directKnownCars.value)

    private fun parse(text: String): List<Car> = text.lines().mapNotNull { line ->
        val parts = line.split('\t', limit = 2)
        val address = parts[0].trim()
        if (address.isEmpty()) null else Car(address, parts.getOrNull(1)?.trim().orEmpty().ifEmpty { address })
    }

    private fun ignored(): List<String> = AppSettings.directIgnoredCars.value.lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun save(context: Context, known: List<Car>, ignored: List<String>) {
        AppSettings.setDirectCars(context, known.joinToString("\n") { "${it.address}\t${it.name}" }, ignored.joinToString("\n"))
    }

    fun isKnown(address: String): Boolean = known().any { it.address.equals(address, ignoreCase = true) }

    /** Da collegare quando il suo Bluetooth si collega: scelta a mano, già ricordata, o nuova se si impara da sole. */
    fun shouldConnect(address: String, offersWirelessAa: Boolean): Boolean {
        if (address.equals(AppSettings.directWirelessDevice.value, ignoreCase = true)) return true
        if (isKnown(address)) return true
        return AppSettings.directWirelessLearn.value && offersWirelessAa && ignored().none { it.equals(address, ignoreCase = true) }
    }

    /** Dopo un collegamento riuscito: ricorda l'auto (e toglie l'avviso «ignorata»). */
    fun remember(context: Context, address: String, name: String?) {
        val label = name?.takeIf { it.isNotBlank() } ?: address
        val list = known().filterNot { it.address.equals(address, ignoreCase = true) } + Car(address, label)
        save(context, list, ignored().filterNot { it.equals(address, ignoreCase = true) })
    }

    fun forget(context: Context, address: String) {
        save(
            context,
            known().filterNot { it.address.equals(address, ignoreCase = true) },
            (ignored() + address).distinct(),
        )
        if (address.equals(AppSettings.directWirelessDevice.value, ignoreCase = true)) AppSettings.setDirectWirelessDevice(context, "")
    }
}
