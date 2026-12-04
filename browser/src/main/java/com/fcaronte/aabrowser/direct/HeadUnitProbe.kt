// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.util.Log
import net.prototux.aare.aap.AapMessage
import net.prototux.aare.aap.ControlMsg
import net.prototux.aare.aap.FrameReader
import net.prototux.aare.aap.FrameWriter
import net.prototux.aare.aap.SocketTransport
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Prova sperimentale (29/11/2026, richiesta dell'utente): Android Auto vero, in modalità
 * sviluppatore, apre un server di sviluppo sulla porta di loopback del telefono stesso
 * (127.0.0.1:5277, "Avvia server dell'head unit": normalmente la raggiunge un PC con
 * `adb forward tcp:5277 tcp:5277` per il DHU). Questa prova si collega a quella porta DAL
 * TELEFONO STESSO, senza adb né un PC: se risponde con un VERSION_RESPONSE, un'app come CarWeb può
 * parlare il protocollo AAP con Android Auto vero come se fosse un'autoradio — l'idea per mostrare
 * in CarWeb quello che Android Auto proietta davvero (navigazione, media) senza Shizuku né un
 * display virtuale, visto che AARE lo fa già con un PC. NON SI SA se Android lascia un'app normale
 * collegarsi a quella porta: solo questa prova lo dice. Si ferma al VERSION_REQUEST in chiaro, mai
 * la stretta di mano TLS.
 */
object HeadUnitProbe {
    private const val TAG = "HeadUnitProbe"
    private const val PORT = 5277

    /**
     * Una frase leggibile di cosa è successo (mostrata in Impostazioni e scritta nel registro, tag
     * [TAG]: `adb logcat -s HeadUnitProbe`). Ogni passo scrive la sua riga PRIMA di tentarlo, così
     * se si blocca o fallisce in silenzio si vede esattamente dove.
     */
    fun probe(): String {
        var socket: Socket? = null
        return try {
            Log.i(TAG, "connecting to 127.0.0.1:$PORT (timeout 2000 ms)")
            socket = Socket()
            socket.connect(InetSocketAddress("127.0.0.1", PORT), 2000)
            Log.i(TAG, "connected: local=${socket.localSocketAddress} remote=${socket.remoteSocketAddress}")
            val transport = SocketTransport(socket)
            val writer = FrameWriter(transport.output) { null }
            val reader = FrameReader(transport.input) { null }
            // Un'autoradio manda il VERSION_REQUEST per prima (protocollo 1.6, come HeadUnitSimulator)
            Log.i(TAG, "sending VERSION_REQUEST (protocol 1.6)")
            writer.write(0, false, false, AapMessage.plaintext(ControlMsg.VERSION_REQUEST, byteArrayOf(0, 1, 0, 6)))
            Log.i(TAG, "sent; waiting for a reply (timeout 3000 ms)")
            socket.soTimeout = 3000
            val response = reader.read()
            Log.i(TAG, "received: $response")
            val isVersion = response.id == ControlMsg.VERSION_RESPONSE
            "collegato, risposta ricevuta: $response" + if (isVersion) " — è un VERSION_RESPONSE, ottimo segno" else " (non è un VERSION_RESPONSE)"
        } catch (error: Exception) {
            Log.w(TAG, "failed: ${error.javaClass.simpleName} ${error.message}", error)
            "niente da fare: ${error.javaClass.simpleName} ${error.message ?: ""}"
        }.also { Log.i(TAG, "result: $it"); runCatching { socket?.close() } }
    }
}
