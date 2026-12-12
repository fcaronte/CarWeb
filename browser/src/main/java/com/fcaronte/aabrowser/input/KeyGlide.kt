package com.fcaronte.aabrowser.input

/**
 * La freccia dell'auto tenuta premuta: il puntatore parte subito, senza scatto, piano all'inizio e poi più veloce fino a un
 * massimo. Il tempo lo conta l'app: le auto mandano la pressione, al più una ripetizione, e poi il rilascio.
 */
object KeyGlide {
    /** Quanto resta lento prima di accelerare (e quanto aspetta la pressione che fa solo comparire il puntatore). */
    const val DELAY_MS = 300L

    /** Lo spostamento minimo di un colpetto, in larghezze dello schermo: certe auto rilasciano il tasto subito. */
    const val TAP_STEP = 1f / 48f
    const val TICK_MS = 16L

    /** Oltre questo il movimento si ferma da solo: il rilascio del tasto si è perso. */
    const val MAX_MS = 6000L

    private const val START_SPEED = 0.2f
    private const val END_SPEED = 0.8f
    private const val RAMP_MS = 1500f

    /** Velocità in larghezze dello schermo al secondo dopo [heldMs] di pressione. */
    fun speed(heldMs: Long): Float {
        val ramp = ((heldMs - DELAY_MS) / RAMP_MS).coerceIn(0f, 1f)
        return START_SPEED + (END_SPEED - START_SPEED) * ramp
    }

    /** Quanto si muove il puntatore in un passo, in larghezze dello schermo. */
    fun step(heldMs: Long): Float = speed(heldMs) * TICK_MS / 1000f
}
