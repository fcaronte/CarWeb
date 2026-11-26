package com.fcaronte.aabrowser.direct

import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import net.prototux.aare.aap.Transport
import java.io.BufferedOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Le autoradio con il cavo portano il telefono in modalità accessorio USB (AOA) con le stringhe produttore «Android», modello
 * «Android Auto», e poi parlano AAP sugli endpoint bulk. Da AARE (net.prototux.aare.transport.UsbAccessoryTransport,
 * GPL-3.0-or-later), adattato.
 */
internal class UsbAccessoryTransport(usb: UsbManager, val accessory: UsbAccessory) : Transport {
    private val fd: ParcelFileDescriptor = usb.openAccessory(accessory)
        ?: throw IOException("cannot open USB accessory ${accessory.model} (permission?)")

    override val name = "usb ${accessory.manufacturer} ${accessory.model} ${accessory.version}"

    // Le letture da un accessorio vogliono buffer di almeno un trasferimento bulk (16 kB), altrimenti il kernel scarta il resto
    override val input: InputStream = FileInputStream(fd.fileDescriptor)

    // Il buffer unisce testa e corpo di un messaggio in una scrittura; ogni messaggio parte comunque da solo (alcune autoradio
    // leggono esattamente un messaggio per trasferimento)
    override val output: OutputStream = BufferedOutputStream(FileOutputStream(fd.fileDescriptor), 64 * 1024)

    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        // Chiudere il descrittore fa tornare con un errore una lettura in attesa
        runCatching { fd.close() }
        runCatching { input.close() }
        runCatching { output.close() }
    }

    companion object {
        /** In accordo con res/xml/accessory_filter.xml. */
        internal val MODELS = setOf("Android Auto", "Android Open Automotive Protocol")

        internal fun isAndroidAuto(accessory: UsbAccessory) = accessory.model in MODELS
    }
}
