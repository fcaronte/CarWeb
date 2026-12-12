package com.fcaronte.aabrowser.voice

/**
 * Subito dopo il collegamento all'auto la ripresa di sistema di Android Auto può far partire un altro lettore (Spotify) DOPO il
 * nostro, e Android toglie l'audio alla pagina appena ripresa. Qui c'è solo la decisione, senza Android (con i suoi test): per
 * [windowMs] dal collegamento, se la pagina che suonava si ferma perché è partito un altro lettore, si dice di premere di nuovo play.
 *
 * Una pausa dell'utente non si annulla mai: dai comandi di Android Auto chiude la guardia, e toccata sulla pagina non fa partire
 * nessun lettore nuovo.
 */
class ResumeGuard(
    private val windowMs: Long = WINDOW_MS,
    private val aroundMs: Long = AROUND_MS,
    private val confirmMs: Long = CONFIRM_MS,
    private val maxReplays: Int = MAX_REPLAYS,
    // Falso quando si sa già chi toglie l'audio (Android Auto che si collega a CarWeb): non compare un lettore nuovo
    private val needsNewPlayer: Boolean = true,
) {
    enum class Action { WAIT, REPLAY, DONE }

    private var startedAt = 0L
    private var players = 0
    private var newPlayerAt = NEVER
    private var wasPlaying = false
    private var stoppedAt = NEVER
    private var replays = 0

    fun start(now: Long, playerCount: Int) {
        startedAt = now
        players = playerCount
        newPlayerAt = NEVER
        wasPlaying = false
        stoppedAt = NEVER
        replays = 0
    }

    fun tick(now: Long, browserPlaying: Boolean, playerCount: Int, userPaused: Boolean, busy: Boolean): Action {
        if (userPaused || now - startedAt > windowMs) return Action.DONE
        if (playerCount > players) newPlayerAt = now
        players = playerCount
        // Una chiamata o l'assistente che ascolta o parla: non si tocca niente
        if (busy) return Action.WAIT
        if (browserPlaying) {
            wasPlaying = true
            stoppedAt = NEVER
            return Action.WAIT
        }
        if (!wasPlaying) return Action.WAIT
        if (stoppedAt == NEVER) stoppedAt = now
        if (now - stoppedAt < confirmMs) return Action.WAIT
        val interrupted = !needsNewPlayer || (newPlayerAt != NEVER && newPlayerAt >= stoppedAt - aroundMs && playerCount > 0)
        wasPlaying = false
        stoppedAt = NEVER
        // Fermata senza che sia partito nessun altro: l'ha voluto l'utente
        if (!interrupted) return Action.DONE
        newPlayerAt = NEVER
        return if (++replays <= maxReplays) Action.REPLAY else Action.DONE
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE
        const val WINDOW_MS = 30_000L
        const val AROUND_MS = 2_500L
        const val CONFIRM_MS = 1_500L
        const val MAX_REPLAYS = 2
    }
}
