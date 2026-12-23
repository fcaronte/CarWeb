package com.fcaronte.aabrowser.phone

import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log

/**
 * Le chiamate dalla pagina Telefono: lo stato (squilla, in corso), rispondere, rifiutare o chiudere, chiamare un contatto o un
 * numero, i recenti. Senza essere l'app telefono di Android: i permessi di rispondere alle chiamate e di chiamare bastano. La
 * schermata di sistema della chiamata e l'audio restano al telefono (e al Bluetooth dell'auto). Numeri e nomi non vanno nel registro.
 */
object PhoneCalls {
    enum class State { IDLE, RINGING, OFFHOOK }

    class Status(val state: State, val number: String, val name: String)

    class Entry(val name: String, val number: String, val time: Long, val type: Int, val contactId: Long = 0)

    class Contact(val name: String, val number: String, val contactId: Long = 0)

    val permissions: Array<String> = arrayOf(
        Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
    )

    fun missing(context: Context): List<String> = permissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ stato

    @Volatile
    private var state = State.IDLE

    /** Lo stato della chiamata per l'interfaccia (la scheda sullo schermo dell'auto): cambia da solo con il telefono. */
    val live = androidx.compose.runtime.mutableStateOf(Status(State.IDLE, "", ""))
    private var appContext: Context? = null

    /** Da quando la chiamata è in corso (orologio del sistema, ms); 0 se non lo è. */
    @Volatile var offhookSince = 0L
        private set

    @Volatile
    private var number = ""
    private var registered = false

    private var startLogs = 0

    // L'ascolto dello stato del telefono: tenuto qui perché il sistema ne ha solo un riferimento debole
    private var keepCallback: Any? = null
    private var keepNumberListener: Any? = null

    /** Comincia ad ascoltare lo stato del telefono (serve READ_PHONE_STATE; il numero chiede anche READ_CALL_LOG). */
    @Synchronized
    fun start(context: Context) {
        lastAsked = android.os.SystemClock.elapsedRealtime()
        if (startLogs < 4) {
            startLogs++
            Log.i("PhoneCalls", "start: listener registered=$registered, READ_PHONE_STATE=${granted(context, Manifest.permission.READ_PHONE_STATE)}")
        }
        val app = context.applicationContext
        appContext = app
        watchAudioMode(app)
        if (registered) return
        if (!granted(context, Manifest.permission.READ_PHONE_STATE)) {
            // Senza il permesso lo stato vero non c'è: la chiamata si riconosce dal modo audio del sistema (squilla, in chiamata),
            // che non chiede permessi; il numero lo sa solo chi ha chiamato da qui
            Log.i("PhoneCalls", "no READ_PHONE_STATE: the call state comes from the audio mode")
            watchAudioMode(app)
            return
        }
        val telephony = app.getSystemService(TelephonyManager::class.java) ?: return
        try {
            // Il sistema tiene l'ascolto solo con un riferimento debole: senza tenerlo qui, dopo un po' il garbage collector lo porta via
            // e le chiamate non arrivano più (visto: una chiamata vera, nessun avviso)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val callback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(callState: Int) = update(callState, "")
                }
                keepCallback = callback
                telephony.registerTelephonyCallback(app.mainExecutor, callback)
                // Il numero di chi chiama lo porta solo l'ascolto vecchio (con il permesso del registro chiamate): si registra anche
                // quello, solo per il numero
                if (granted(app, Manifest.permission.READ_CALL_LOG)) {
                    @Suppress("DEPRECATION")
                    val numberListener = object : PhoneStateListener() {
                        @Deprecated("Deprecated in Java")
                        override fun onCallStateChanged(callState: Int, phoneNumber: String?) {
                            if (!phoneNumber.isNullOrEmpty() && callState != TelephonyManager.CALL_STATE_IDLE) {
                                number = phoneNumber
                                publish()
                            }
                        }
                    }
                    keepNumberListener = numberListener
                    runCatching {
                        @Suppress("DEPRECATION")
                        telephony.listen(numberListener, PhoneStateListener.LISTEN_CALL_STATE)
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(callState: Int, phoneNumber: String?) = update(callState, phoneNumber.orEmpty())
                }
                keepCallback = listener
                @Suppress("DEPRECATION")
                telephony.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
            }
            registered = true
            Log.i("PhoneCalls", "listening to the call state")
        } catch (error: Exception) {
            Log.w("PhoneCalls", "cannot listen to the call state: ${error.javaClass.simpleName}")
            watchAudioMode(app)
        }
    }

    private var watching = false
    private var lastAsked = 0L
    private const val IDLE_WATCH_MS = 60_000L

    /** Di nuovo collegati all'auto: il controllo fermato fuori dall'auto riparte (se qualcuno l'aveva avviato). */
    @Synchronized
    fun resumeWatching() {
        appContext?.let(::watchAudioMode)
    }
    private var lastMode = -1
    private var modeCalls = 0
    private var idleCalls = 0
    @Volatile
    private var simulated = false

    /**
     * Ogni secondo il modo audio del sistema (squilla, in chiamata), che non chiede permessi. Serve da riserva: senza il permesso o se
     * il sistema non avvisa (visto: una chiamata arrivata con la modalità diretta e nessun avviso), la chiamata si riconosce da qui;
     * con lo stato vero attivo vale quello, e il modo audio lo corregge solo se dice «in chiamata» per due controlli di fila mentre
     * lo stato dice «libero». Il modo si scrive nel registro quando cambia (solo un numero).
     */
    private fun watchAudioMode(app: Context) {
        if (watching) return
        val audio = app.getSystemService(android.media.AudioManager::class.java) ?: return
        watching = true
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        handler.post(object : Runnable {
            override fun run() {
                // Fuori dall'auto, senza chiamate e senza richieste da un po', il controllo si ferma: prima girava per sempre
                if (!PhoneMessagesGate.wanted && state == State.IDLE &&
                    android.os.SystemClock.elapsedRealtime() - lastAsked > IDLE_WATCH_MS
                ) {
                    watching = false
                    return
                }
                val mode = audio.mode
                if (mode != lastMode) {
                    lastMode = mode
                    Log.i("PhoneCalls", "audio mode $mode (state $state, listener registered=$registered)")
                }
                val wanted = when (mode) {
                    android.media.AudioManager.MODE_RINGTONE -> State.RINGING
                    android.media.AudioManager.MODE_IN_CALL -> State.OFFHOOK
                    else -> State.IDLE
                }
                if (!registered) {
                    if (wanted != state && !simulated) update(stateCode(wanted), "")
                    modeCalls = 0
                } else if (wanted != State.IDLE && state == State.IDLE) {
                    idleCalls = 0
                    if (++modeCalls >= 2) {
                        Log.i("PhoneCalls", "the system did not tell the call state: using the audio mode")
                        update(stateCode(wanted), "")
                        modeCalls = 0
                    }
                } else if (wanted == State.IDLE && state != State.IDLE && !simulated) {
                    // Lo stato dice «in chiamata» (o squilla) ma l'audio è tornato normale da qualche secondo: la chiamata è finita e
                    // il sistema non l'ha detto (visto: chiusa dal telefono, la striscia «In chiamata» restava sull'auto)
                    modeCalls = 0
                    if (++idleCalls >= 4) {
                        Log.i("PhoneCalls", "the audio mode is normal again: the call is over")
                        update(TelephonyManager.CALL_STATE_IDLE, "")
                        idleCalls = 0
                    }
                } else {
                    modeCalls = 0
                    idleCalls = 0
                }
                handler.postDelayed(this, 1000)
            }
        })
    }

    private fun stateCode(state: State): Int = when (state) {
        State.RINGING -> TelephonyManager.CALL_STATE_RINGING
        State.OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
        State.IDLE -> TelephonyManager.CALL_STATE_IDLE
    }

    private fun update(callState: Int, incoming: String) {
        simulated = false
        val before = state
        state = when (callState) {
            TelephonyManager.CALL_STATE_RINGING -> State.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> State.OFFHOOK
            else -> State.IDLE
        }
        if (incoming.isNotEmpty()) number = incoming
        if (state == State.IDLE) { number = ""; hint = "" }
        if (before == State.IDLE && state != State.IDLE) callStartedAt = android.os.SystemClock.elapsedRealtime()
        if (state != before) Log.i("PhoneCalls", "call state: $before -> $state")
        if (state == State.OFFHOOK) { if (offhookSince == 0L) offhookSince = android.os.SystemClock.elapsedRealtime() } else offhookSince = 0L
        publish()
    }

    /** Una chiamata finta (Impostazioni > Prova): [callState] è IDLE, RINGING o OFFHOOK; solo la scheda sull'auto, niente chiamata vera. */
    fun simulate(callState: State, number: String, name: String) {
        simulated = callState != State.IDLE
        state = callState
        this.number = if (callState == State.IDLE) "" else number
        offhookSince = if (callState == State.OFFHOOK) android.os.SystemClock.elapsedRealtime() else 0L
        live.value = Status(callState, this.number, if (callState == State.IDLE) "" else name)
        appContext?.let { CarAlerts.onCall(it, live.value) }
    }

    /**
     * Il nome di chi chiama, letto dalla notifica di chiamata dell'app telefono (il titolo): da Android 12 lo stato della chiamata
     * non porta più il numero, e il nome arriva così anche senza i permessi della rubrica e del registro chiamate. Serve l'accesso
     * alle notifiche (lo stesso dei messaggi). Si dimentica a chiamata finita; mai nel registro.
     */
    fun noteCallNotification(title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        hint = clean
        hintAt = android.os.SystemClock.elapsedRealtime()
        // Solo lo stato, mai chi chiama: serve a capire sui vari telefoni se una chiamata di un'app (WhatsApp) passa da Android
        // come chiamata normale (scheda in auto) o resta solo una notifica (21/12/2026)
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("PhoneCalls", "call notification seen: the phone's call state is $state")
        if (state != State.IDLE) publish()
    }

    @Volatile
    private var hint = ""

    // Quando è arrivato il nome e quando è cominciata la chiamata: la notifica può arrivare un attimo prima dello stato; una più vecchia
    // (una chiamata persa di prima) non vale
    @Volatile
    private var hintAt = 0L
    @Volatile
    private var callStartedAt = 0L

    private fun publish() {
        val app = appContext
        val n = number
        val fromContacts = if (app != null && n.isNotEmpty() && granted(app, Manifest.permission.READ_CONTACTS)) nameOf(app, n) else ""
        val valid = hint.isNotEmpty() && hintAt >= callStartedAt - 10_000L
        live.value = Status(state, n, fromContacts.ifBlank { if (valid) hint else "" })
        app?.let { CarAlerts.onCall(it, live.value) }
    }

    fun status(context: Context): Status {
        start(context)
        val n = number
        return Status(state, n, if (n.isNotEmpty() && granted(context, Manifest.permission.READ_CONTACTS)) nameOf(context, n) else "")
    }

    // ------------------------------------------------------------------ azioni

    fun answer(context: Context): Boolean = try {
        if (!granted(context, Manifest.permission.ANSWER_PHONE_CALLS)) false
        else { context.getSystemService(TelecomManager::class.java)?.acceptRingingCall(); true }
    } catch (_: SecurityException) {
        false
    }

    /** Rifiuta la chiamata che squilla o chiude quella in corso. */
    @Suppress("DEPRECATION")
    fun hangUp(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !granted(context, Manifest.permission.ANSWER_PHONE_CALLS)) false
        else context.getSystemService(TelecomManager::class.java)?.endCall() == true
    } catch (_: SecurityException) {
        false
    }

    /**
     * Un collegamento `tel:` toccato in una pagina (il «Chiama» di un negozio trovato con la ricerca): sempre consumato, così la WebView
     * non prova ad aprirlo (errore di schema sconosciuto); chiama con la nostra gestione (scheda della chiamata sull'auto, rispondi e
     * riaggancia) solo se è la pagina principale e un tocco vero dell'utente: una pubblicità in un riquadro non fa partire chiamate.
     * Nel registro mai il numero.
     */
    fun fromLink(context: Context, url: String, mainFrame: Boolean, gesture: Boolean): Boolean {
        if (!url.startsWith("tel:", ignoreCase = true)) return false
        if (!mainFrame || !gesture) {
            android.util.Log.i("PhoneCalls", "tel link ignored (mainFrame=$mainFrame, tap=$gesture)")
            return true
        }
        val app = context.applicationContext
        val number = Uri.decode(url.substring(4)).substringBefore(';').substringBefore('?')
        if (!call(app, number)) {
            android.util.Log.i("PhoneCalls", "tel link: call refused (no permission or no valid number)")
            MessageSpeaker.speak(app, app.getString(com.fcaronte.aabrowser.R.string.phone_say_no_permission))
        } else android.util.Log.i("PhoneCalls", "tel link: calling")
        return true
    }

    /** Chiama [target]: solo cifre, più, asterisco e cancelletto. */
    @SuppressLint("MissingPermission") // CALL_PHONE è controllato (granted) prima di arrivare a placeCall
    fun call(context: Context, target: String): Boolean {
        val clean = target.filter { it.isDigit() || it in "+*#" }
        if (clean.isEmpty() || clean.length > 32 || !granted(context, Manifest.permission.CALL_PHONE)) return false
        val uri = Uri.fromParts("tel", clean, null)
        // Il numero chiamato: la scheda sull'auto lo mostra (con Android 12+ lo stato non porta il numero)
        number = clean
        start(context)
        // Prima TelecomManager: dallo schermo dell'auto (modalità diretta) l'app non è davanti e un'attività di chiamata avviata dallo
        // sfondo, o da un contesto di un altro schermo, non parte; il servizio di telefonia la fa partire da sé
        try {
            context.getSystemService(TelecomManager::class.java)?.let {
                it.placeCall(uri, android.os.Bundle())
                return true
            }
        } catch (error: Exception) {
            android.util.Log.i("PhoneCalls", "placeCall failed: ${error.javaClass.simpleName}")
        }
        return try {
            context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (error: Exception) {
            android.util.Log.i("PhoneCalls", "call activity failed: ${error.javaClass.simpleName}")
            false
        }
    }

    // ------------------------------------------------------------------ elenchi

    fun recents(context: Context, limit: Int = 30): List<Entry> {
        if (!granted(context, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val result = ArrayList<Entry>()
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE, CallLog.Calls.CACHED_LOOKUP_URI),
                null, null, "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < limit) {
                    // L'ultimo pezzo dell'indirizzo di ricerca del contatto è il suo numero (per la foto)
                    val id = cursor.getString(4)?.substringAfterLast('/')?.toLongOrNull() ?: 0L
                    result.add(Entry(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(), cursor.getLong(2), cursor.getInt(3), id))
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    /**
     * I contatti per [query]. Con un nome: quelli che lo contengono. Con solo cifre, come si digita su un telefono: il numero che
     * le contiene, e anche i nomi le cui lettere stanno su quei tasti (626 = «Mar…»): ricerca «intelligente» alla T9.
     */
    fun contacts(context: Context, query: String, limit: Int = 20): List<Contact> {
        if (!granted(context, Manifest.permission.READ_CONTACTS) || query.isBlank()) return emptyList()
        val q = query.trim()
        val digits = q.filter { it.isDigit() }
        return if (q.all { it.isDigit() || it in "+*# " } && digits.isNotEmpty()) smartContacts(context, digits, limit) else byName(context, q, limit)
    }

    private fun byName(context: Context, query: String, limit: Int): List<Contact> {
        val result = ArrayList<Contact>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.CONTACT_ID),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$query%"),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < limit) {
                    result.add(Contact(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(), cursor.getLong(2)))
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun smartContacts(context: Context, digits: String, limit: Int): List<Contact> {
        val scored = ArrayList<Pair<Int, Contact>>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.CONTACT_ID),
                null, null, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && scored.size < MAX_SCANNED) {
                    val contact = Contact(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(), cursor.getLong(2))
                    val score = smartScore(contact.name, contact.number, digits)
                    if (score > 0) scored.add(score to contact)
                }
            }
        } catch (_: Exception) {
        }
        return scored.sortedWith(compareByDescending<Pair<Int, Contact>> { it.first }.thenBy { it.second.name }).take(limit).map { it.second }
    }

    private const val MAX_SCANNED = 5000

    /** La foto del contatto (miniatura, JPEG o PNG come l'ha salvata il telefono); null se non ce l'ha o manca il permesso. */
    fun photo(context: Context, contactId: Long): ByteArray? {
        if (contactId <= 0 || !granted(context, Manifest.permission.READ_CONTACTS)) return null
        return try {
            val uri = android.content.ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
            ContactsContract.Contacts.openContactPhotoInputStream(context.contentResolver, uri, false)?.use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
    }

    /** I tasti di un telefono: abc=2 def=3 ghi=4 jkl=5 mno=6 pqrs=7 tuv=8 wxyz=9. Le altre lettere e i segni non contano. */
    internal fun t9(text: String): String {
        val plain = java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        val out = StringBuilder()
        for (c in plain) {
            out.append(
                when (c) {
                    in 'a'..'c' -> '2'
                    in 'd'..'f' -> '3'
                    in 'g'..'i' -> '4'
                    in 'j'..'l' -> '5'
                    in 'm'..'o' -> '6'
                    in 'p'..'s' -> '7'
                    in 't'..'v' -> '8'
                    in 'w'..'z' -> '9'
                    ' ' -> ' '
                    else -> continue
                }
            )
        }
        return out.toString()
    }

    /**
     * Quanto un contatto corrisponde a [digits]: la parola del nome che comincia con quei tasti pesa di più, poi tutto il nome,
     * poi il numero che comincia con le cifre, poi che le contiene. 0 = niente.
     */
    internal fun smartScore(name: String, number: String, digits: String): Int {
        val keys = t9(name)
        val numberDigits = number.filter { it.isDigit() }
        return when {
            keys.split(' ').any { it.startsWith(digits) } -> 4
            keys.replace(" ", "").startsWith(digits) -> 3
            numberDigits.startsWith(digits) || numberDigits.removePrefix("39").startsWith(digits) -> 2
            digits.length >= 3 && (keys.replace(" ", "").contains(digits) || numberDigits.contains(digits)) -> 1
            else -> 0
        }
    }

    private fun nameOf(context: Context, number: String): String = try {
        context.contentResolver.query(
            Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null
        )?.use { if (it.moveToFirst()) it.getString(0).orEmpty() else "" }.orEmpty()
    } catch (_: Exception) {
        ""
    }
}
