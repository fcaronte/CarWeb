// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import aap_protobuf.service.control.message.AuthResponseOuterClass.AuthResponse
import android.content.Context
import android.util.Log
import net.prototux.aare.aap.AapMessage
import net.prototux.aare.aap.ControlMsg
import net.prototux.aare.aap.Cryptor
import net.prototux.aare.aap.FrameReader
import net.prototux.aare.aap.FrameWriter
import net.prototux.aare.aap.SocketTransport
import net.prototux.aare.aap.cert.SelfSignedCertificate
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
 * display virtuale, visto che AARE lo fa già con un PC. Confermato in auto dall'utente (29/11/2026):
 * un'app normale PUÒ collegarsi a quella porta e riceve un vero VERSION_RESPONSE.
 *
 * 04/12/2026 (punto 7 della lista dell'utente): aggiunta la stretta di mano TLS, con lo stesso
 * principio di `HeadUnitSimulator` (modulo `aap`, usato finora solo nei test) — CarWeb gioca la
 * parte dell'autoradio (TLS CLIENT): un certificato usa-e-getta ([SelfSignedCertificate], mai quello
 * di Google: qui non serve, perché in modo client [Cryptor] accetta qualunque certificato del
 * server, vedi il commento in `Cryptor.kt`). Fatta la stretta di mano manda AUTH_COMPLETE (come fa
 * l'autoradio vera e [HeadUnitSimulator]) e si ferma lì: la prossima cosa che Android Auto manda
 * (prevista una SERVICE_DISCOVERY_REQUEST) è solo letta e mostrata, non ancora risposta — serve
 * prima decidere quali servizi dichiarare (video/audio/input) e avere un decoder video pronto.
 * Provato dall'utente (04/12/2026): con un certificato autofirmato, e anche con quello di Google salvato per la
 * modalità diretta (nato per il ruolo del TELEFONO, non dell'autoradio), Android Auto chiude comunque durante la
 * stretta di mano («errore di comunicazione 7»). Cercato un vero certificato da AUTORADIO: quello di una JVC
 * Kenwood vera, firmato da Google, finito nei progetti open source (aasdk/OpenAuto/Crankshaft — che con questo
 * girano da anni contro Android Auto vero, Waze e Maps compresi) e pubblicato con la sua chiave privata in
 * chiaro ([HeadUnitCertificate], da scaricare a parte in Impostazioni). Si prova con quello, per primo.
 */
object HeadUnitProbe {
    private const val TAG = "HeadUnitProbe"
    private const val PORT = 5277

    // Oltre questo numero di messaggi scambiati durante la stretta di mano, qualcosa non va: si
    // smette di aspettare invece di restare bloccati per sempre
    private const val MAX_HANDSHAKE_MESSAGES = 20

    /**
     * Una frase leggibile di cosa è successo (mostrata in Impostazioni e scritta nel registro, tag
     * [TAG]: `adb logcat -s HeadUnitProbe`). Ogni passo scrive la sua riga PRIMA di tentarlo, così
     * se si blocca o fallisce in silenzio si vede esattamente dove.
     */
    fun probe(context: Context): String {
        var socket: Socket? = null
        var certificate = "autofirmato"
        var handshaking = false
        // 04/12/2026: il «Server di sviluppo» di CarWeb (direct_dev_server) ascolta anche lui su
        // 127.0.0.1:5277 per il suo modo «self»: se è già in ascolto riceve lui questa connessione,
        // non Android Auto vero (vedi HeadUnitSession per il log che l'ha confermato)
        val warning = if (com.fcaronte.aabrowser.settings.AppSettings.directDevServer.value)
            "ATTENZIONE: il «Server di sviluppo» di CarWeb (sopra, Modalità diretta) è acceso e potrebbe aver risposto lui al posto di Android Auto vero, sulla stessa porta: spegnilo e riprova per essere sicuro. "
        else ""
        return try {
            Log.i(TAG, "connecting to 127.0.0.1:$PORT (timeout 2000 ms)")
            socket = Socket()
            socket.connect(InetSocketAddress("127.0.0.1", PORT), 2000)
            Log.i(TAG, "connected: local=${socket.localSocketAddress} remote=${socket.remoteSocketAddress}")
            val transport = SocketTransport(socket)
            val headUnit = HeadUnitCertificate.identity(context)
            val phone = DirectCertificate.identity(context)
            val cryptor = if (headUnit != null) {
                certificate = "JVC Kenwood (aasdk)"
                Cryptor(headUnit.certificate, headUnit.privateKey, headUnit.chain, client = true)
            } else if (phone != null) {
                certificate = "quello di Google salvato (ruolo telefono)"
                Cryptor(phone.certificate, phone.privateKey, phone.chain, client = true)
            } else {
                val own = SelfSignedCertificate.generate("CarWeb head unit probe")
                Cryptor(own.certificate, own.keyPair.private, client = true)
            }
            Log.i(TAG, "head unit certificate: $certificate")
            // Prima della stretta di mano i messaggi viaggiano in chiaro; dopo AUTH_COMPLETE si cifra
            // (lo stesso schema di HeadUnitSimulator: la lambda guarda tlsUp a ogni frame, non una volta sola)
            var tlsUp = false
            val writer = FrameWriter(transport.output) { if (tlsUp) cryptor else null }
            val reader = FrameReader(transport.input) { if (tlsUp) cryptor else null }
            fun sendPlain(id: Int, body: ByteArray) = writer.write(0, false, false, AapMessage.plaintext(id, body))

            // Un'autoradio manda il VERSION_REQUEST per prima (protocollo 1.6, come HeadUnitSimulator)
            Log.i(TAG, "sending VERSION_REQUEST (protocol 1.6)")
            sendPlain(ControlMsg.VERSION_REQUEST, byteArrayOf(0, 1, 0, 6))
            Log.i(TAG, "sent; waiting for a reply (timeout 3000 ms)")
            socket.soTimeout = 3000
            val versionResponse = reader.read()
            Log.i(TAG, "received: $versionResponse")
            if (versionResponse.id != ControlMsg.VERSION_RESPONSE) {
                return "collegato, risposta ricevuta: $versionResponse (non è un VERSION_RESPONSE)"
            }

            Log.i(TAG, "VERSION_RESPONSE received: starting TLS handshake as client")
            handshaking = true
            cryptor.beginHandshake()
            sendPlain(ControlMsg.ENCAPSULATED_SSL, cryptor.handshake(ByteArray(0)))
            var rounds = 0
            while (!cryptor.handshakeDone) {
                rounds++
                if (rounds > MAX_HANDSHAKE_MESSAGES) return "stretta di mano TLS non conclusa dopo $rounds messaggi"
                val msg = reader.read()
                if (msg.id != ControlMsg.ENCAPSULATED_SSL) return "durante la stretta di mano TLS è arrivato $msg, non ENCAPSULATED_SSL"
                val out = cryptor.handshake(msg.bodyBytes())
                if (out.isNotEmpty()) sendPlain(ControlMsg.ENCAPSULATED_SSL, out)
            }
            Log.i(TAG, "TLS handshake done: protocol=${cryptor.protocol} cipher=${cryptor.cipherSuite}")

            // Finita la nostra parte della stretta di mano, l'autoradio manda AUTH_COMPLETE (vedi
            // HeadUnitSimulator.control(), caso ENCAPSULATED_SSL): da qui in poi i frame sono cifrati
            sendPlain(ControlMsg.AUTH_COMPLETE, AuthResponse.newBuilder().setStatus(0).build().toByteArray())
            tlsUp = true
            Log.i(TAG, "AUTH_COMPLETE sent; waiting for Android Auto's next message (timeout 5000 ms)")
            socket.soTimeout = 5000
            val next = reader.read()
            Log.i(TAG, "after the handshake: $next")
            val isDiscovery = next.id == ControlMsg.SERVICE_DISCOVERY_REQUEST
            warning + "stretta di mano TLS riuscita (protocollo ${cryptor.protocol}, cifrario ${cryptor.cipherSuite}); dopo AUTH_COMPLETE è arrivato $next" +
                if (isDiscovery) " — è una SERVICE_DISCOVERY_REQUEST, come previsto (non ancora risposta)" else " (non è una SERVICE_DISCOVERY_REQUEST)"
        } catch (error: Exception) {
            Log.w(TAG, "failed: ${error.javaClass.simpleName} ${error.message}", error)
            if (handshaking && error is java.io.EOFException) {
                warning + "Android Auto ha chiuso durante la stretta di mano o subito dopo: rifiuta il certificato ($certificate). " +
                    "Prima di riprovare riavvia il server dell'head unit"
            } else {
                warning + "niente da fare: ${error.javaClass.simpleName} ${error.message ?: ""} (certificato: $certificate)"
            }
        }.also { Log.i(TAG, "result: $it"); runCatching { socket?.close() } }
    }
}
