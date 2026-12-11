package com.fcaronte.aabrowser.mediaservice

import android.media.AudioAttributes
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import com.fcaronte.aabrowser.smartphone.VirtualAppAudio
import com.fcaronte.aabrowser.utils.StartupClock
import com.fcaronte.aabrowser.voice.ResumeGuard
import com.fcaronte.aabrowser.voice.VoiceCommands
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TICK_MS = 300L

/** Dopo il collegamento all'auto tiene d'occhio la pagina ripresa e preme di nuovo play se un altro lettore le prende l'audio. */
internal fun CarMediaService.startResumeGuard(): Job? {
    val manager = getSystemService(AudioManager::class.java) ?: return null
    fun players() = manager.activePlaybackConfigurations.count {
        it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA || it.audioAttributes.usage == AudioAttributes.USAGE_UNKNOWN
    }
    val guard = ResumeGuard()
    guard.start(SystemClock.elapsedRealtime(), players())
    return serviceScope.launch {
        while (true) {
            delay(TICK_MS)
            val action = guard.tick(
                SystemClock.elapsedRealtime(), CarMediaService.isBrowserPlaying(), players(),
                isUserPaused, VirtualAppAudio.voiceBusy(manager)
            )
            if (action == ResumeGuard.Action.DONE) break
            if (action == ResumeGuard.Action.REPLAY) {
                Log.i("ResumePoint", "another player took the audio right after the resume: playing again")
                StartupClock.note("another app took the audio: playing again")
                CarMediaService.sendPlayerCommand(VoiceCommands.PlayerAction.PLAY)
            }
        }
    }
}
