package com.fcaronte.aabrowser.smartphone
import com.fcaronte.aabrowser.smartphone.VirtualDisplayService.Capture
import com.fcaronte.aabrowser.smartphone.VirtualDisplayService.Companion.TAG
import com.fcaronte.aabrowser.smartphone.VirtualDisplayService.Companion.systemContext
import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.ContextWrapper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log

/** Audio capture helpers of the shell service (audio policy, REMOTE_SUBMIX, the fake shell app info). */

@SuppressLint("NewApi", "MissingPermission", "WrongConstant") // 8 = REMOTE_SUBMIX, nascosta nell'SDK
internal fun VirtualDisplayService.startSubmixCapture(sampleRate: Int, channels: Int): ParcelFileDescriptor? = try {
    val fake = object : android.content.ContextWrapper(systemContext()) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getAttributionSource(): android.content.AttributionSource =
            android.content.AttributionSource.Builder(VirtualDisplayService.SHELL_UID).setPackageName("com.android.shell").build()
    }
    val format = android.media.AudioFormat.Builder()
        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(sampleRate)
        .setChannelMask(if (channels == 2) android.media.AudioFormat.CHANNEL_IN_STEREO else android.media.AudioFormat.CHANNEL_IN_MONO)
        .build()
    val chunk = ByteArray(sampleRate * channels * 2 / 50)
    val record = android.media.AudioRecord.Builder()
        .setContext(fake)
        .setAudioSource(8) // REMOTE_SUBMIX
        .setAudioFormat(format)
        .setBufferSizeInBytes(chunk.size * 10)
        .build()
    val pipe = ParcelFileDescriptor.createPipe()
    val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
    val running = java.util.concurrent.atomic.AtomicBoolean(true)
    val thread = Thread({
        try {
            record.startRecording()
            while (running.get()) {
                val read = record.read(chunk, 0, chunk.size)
                if (read <= 0) continue
                out.write(chunk, 0, read)
            }
        } catch (error: Throwable) {
            Log.i(TAG, "submix capture ended: ${error.javaClass.simpleName}")
        } finally {
            running.set(false)
            runCatching { out.close() }
            runCatching { record.stop() }
        }
    }, "carweb-submix-capture")
    captures[0] = Capture(null, null, record, thread, running)
    thread.start()
    Log.i(TAG, "submix capture started ${sampleRate}Hz x$channels")
    lastAudioError += " | submix capture started"
    pipe[0]
} catch (error: Throwable) {
    lastAudioError += " | submix: ${error.javaClass.simpleName}: ${error.message}".take(200)
    null
}

/**
 * Nel processo della shell non c'è un'app: ActivityThread.currentOpPackageName() è null e AudioRecord non si crea
 * («Failed to build AudioRecord»). Come fa scrcpy, si mette nel processo un'app finta con il pacchetto della shell.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
internal fun VirtualDisplayService.fillShellAppInfo() {
    if (appInfoFilled == "yes") return
    try {
        val threadClass = Class.forName("android.app.ActivityThread")
        val thread = threadClass.getMethod("currentActivityThread").invoke(null)
            ?: threadClass.getMethod("systemMain").invoke(null)
        val dataClass = Class.forName("android.app.ActivityThread\$AppBindData")
        val constructor = dataClass.getDeclaredConstructor().apply { isAccessible = true }
        val data = constructor.newInstance()
        val info = android.content.pm.ApplicationInfo().apply { packageName = "com.android.shell"; uid = VirtualDisplayService.SHELL_UID }
        dataClass.getDeclaredField("appInfo").apply { isAccessible = true }.set(data, info)
        threadClass.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(thread, data)
        // Come AARE (30/11/2026, Android 16): senza un'applicazione che dica «la shell» il registratore della politica audio prende il
        // pacchetto del processo (CarWeb) e Android 16 lo rifiuta per l'uid della shell: si fa risultare anche l'applicazione iniziale
        runCatching {
            val app = android.app.Application()
            android.content.ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", android.content.Context::class.java)
                .apply { isAccessible = true }.invoke(app, context)
            threadClass.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(thread, app)
        }.onFailure { appInfoFilled = "partial ${it.javaClass.simpleName}" }
        if (appInfoFilled != "no" && appInfoFilled.startsWith("partial")) return
        appInfoFilled = "yes"
    } catch (error: Throwable) {
        appInfoFilled = "failed ${error.javaClass.simpleName}"
    }
}

internal fun VirtualDisplayService.unregisterPolicy(audioManager: Any?, policy: Any?) {
    if (audioManager == null || policy == null) return
    runCatching {
        android.media.AudioManager::class.java
            .getMethod("unregisterAudioPolicy", Class.forName("android.media.audiopolicy.AudioPolicy"))
            .invoke(audioManager, policy)
    }
}

internal fun VirtualDisplayService.stopCapture(kind: Int) {
    val capture = captures.remove(kind) ?: return
    capture.running.set(false)
    unregisterPolicy(capture.audioManager, capture.policy)
    runCatching { capture.record.release() }
    Log.i(TAG, "audio capture $kind stopped")
}
