package com.fcaronte.aabrowser.direct

import android.net.LocalSocket
import net.prototux.aare.aap.Transport
import java.io.InputStream
import java.io.OutputStream

/** Un canale verso l'autoradio su un socket locale (il server di sviluppo, raggiunto da `adb forward`). */
internal class LocalSocketTransport(private val socket: LocalSocket, override val name: String = "local socket") : Transport {
    override val input: InputStream = socket.inputStream
    override val output: OutputStream = socket.outputStream

    override fun close() {
        runCatching { socket.shutdownInput() }
        runCatching { socket.shutdownOutput() }
        runCatching { socket.close() }
    }
}
