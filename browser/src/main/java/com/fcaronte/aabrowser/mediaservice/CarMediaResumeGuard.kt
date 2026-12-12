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

private const val HEAD_UNIT_WINDOW_MS = 12_000L

/**
 * Android Auto che si collega a CarWeb (scheda «Android Auto») prende l'audio anche se non suona niente: la pagina che suonava si
 * fermava. Per [HEAD_UNIT_WINDOW_MS] dal collegamento le si ripreme play, una volta; mai dopo una pausa dai comandi del player, né
 * se intanto Android Auto chiede di suonare (chi chiama annulla il lavoro).
 */
internal fun CarMediaService.keepPlayingThrough(): Job? {
    val manager = getSystemService(AudioManager::class.java) ?: return null
    val guard = ResumeGuard(windowMs = HEAD_UNIT_WINDOW_MS, maxReplays = 1, needsNewPlayer = false)
    guard.start(SystemClock.elapsedRealtime(), 0)
    return serviceScope.launch {
        while (true) {
            val action = guard.tick(
                SystemClock.elapsedRealtime(), CarMediaService.isBrowserPlaying(), 0, isUserPaused, VirtualAppAudio.voiceBusy(manager)
            )
            if (action == ResumeGuard.Action.DONE) break
            if (action == ResumeGuard.Action.REPLAY) {
                Log.i("ResumePoint", "Android Auto took the audio while connecting: playing again")
                StartupClock.note("Android Auto took the audio: playing again")
                CarMediaService.sendPlayerCommand(VoiceCommands.PlayerAction.PLAY)
            }
            delay(TICK_MS)
        }
    }
}
