package com.fcaronte.aabrowser.phone

/** Quando [MessageListener] deve essere collegato: solo la decisione, senza Android ([PhoneMessagesGate] la esegue). */
object ListenerPolicy {
    enum class Action {
        /** Niente da fare. */
        NONE,

        /** Serve e non è collegato: lo si chiede ad Android. */
        REBIND,

        /** Serve ed è collegato: si annulla uno scollegamento in attesa. */
        KEEP,

        /** Non serve ed è collegato: scollegarlo dopo l'attesa. */
        UNBIND_LATER,
    }

    /**
     * Se le notifiche servono adesso. `null` = non si sa ancora: [carConnected] arriva in ritardo dopo l'avvio del processo, e
     * finché non arriva non si scollega niente.
     */
    fun wanted(available: Boolean, carConnected: Boolean?, directActive: Boolean): Boolean? = when {
        !available -> false
        directActive || carConnected == true -> true
        carConnected == null -> null
        else -> false
    }

    fun action(wanted: Boolean?, connected: Boolean): Action = when (wanted) {
        null -> Action.NONE
        true -> if (connected) Action.KEEP else Action.REBIND
        false -> if (connected) Action.UNBIND_LATER else Action.NONE
    }
}
