package com.fcaronte.aabrowser.direct

import android.util.Log
import net.prototux.aare.aap.AapLog

/** Il registro del protocollo (modulo `aap`) nel registro di Android, con l'etichetta AapProtocol. Niente indirizzi di siti né dati dell'utente. */
internal object DirectLog : AapLog {
    override fun d(msg: String) {
        Log.d("AapProtocol", msg)
    }

    override fun i(msg: String) {
        Log.i("AapProtocol", msg)
    }

    override fun w(msg: String, t: Throwable?) {
        Log.w("AapProtocol", msg, t)
    }

    override fun e(msg: String, t: Throwable?) {
        Log.e("AapProtocol", msg, t)
    }
}
