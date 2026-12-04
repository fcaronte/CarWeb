package com.fcaronte.aabrowser.smartphone

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val BT_TAG = "VirtualDisplayService"

/**
 * Riconnette i profili vivavoce (HEADSET) e musica (A2DP) di un dispositivo Bluetooth già accoppiato: usato dopo
 * che la modalità diretta wireless libera il Bluetooth dell'autoradio aftermarket (vedi `WirelessConnector`,
 * richiesta dell'utente 04/12/2026: ridare subito le chiamate al Bluetooth vero dell'auto, scelto nelle
 * Impostazioni, invece di aspettare che il telefono ci pensi da solo). `connect(BluetoothDevice)` di
 * `BluetoothHeadset`/`BluetoothA2dp` è un metodo nascosto che chiede `BLUETOOTH_PRIVILEGED`: la shell di Shizuku
 * (uid 2000) ce l'ha già, un'app normale no.
 */
internal fun VirtualDisplayService.connectBluetoothDeviceImpl(address: String): String {
    val adapter = BluetoothAdapter.getDefaultAdapter() ?: return "ERROR:no Bluetooth adapter"
    val device = try {
        adapter.getRemoteDevice(address)
    } catch (error: IllegalArgumentException) {
        return "ERROR:invalid address"
    }
    val results = intArrayOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP).map { profile ->
        connectBluetoothProfile(this.context, adapter, device, profile)
    }
    return "OK:${results.joinToString(", ")}"
}

private fun connectBluetoothProfile(
    context: android.content.Context, adapter: BluetoothAdapter, device: BluetoothDevice, profile: Int,
): String {
    val name = if (profile == BluetoothProfile.HEADSET) "headset" else "a2dp"
    val latch = CountDownLatch(1)
    var proxy: BluetoothProfile? = null
    val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(connectedProfile: Int, service: BluetoothProfile?) {
            proxy = service
            latch.countDown()
        }
        override fun onServiceDisconnected(disconnectedProfile: Int) {}
    }
    adapter.getProfileProxy(context, listener, profile)
    val got = latch.await(3, TimeUnit.SECONDS)
    val service = proxy
    if (!got || service == null) return "$name: no proxy"
    return try {
        val connect = service.javaClass.getMethod("connect", BluetoothDevice::class.java)
        val accepted = connect.invoke(service, device) as? Boolean ?: false
        "$name: ${if (accepted) "requested" else "refused"}"
    } catch (error: Throwable) {
        Log.w(BT_TAG, "connect $name failed", error)
        "$name: ${error.javaClass.simpleName}"
    } finally {
        runCatching { adapter.closeProfileProxy(profile, service) }
    }
}
