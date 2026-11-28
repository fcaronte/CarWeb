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

    /** Comincia ad ascoltare lo stato del telefono (serve READ_PHONE_STATE; il numero chiede anche READ_CALL_LOG). */
    @Synchronized
    fun start(context: Context) {
        if (registered || !granted(context, Manifest.permission.READ_PHONE_STATE)) return
        val app = context.applicationContext
        appContext = app
        val telephony = app.getSystemService(TelephonyManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                telephony.registerTelephonyCallback(app.mainExecutor, object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(callState: Int) = update(callState, "")
                })
            } else {
                @Suppress("DEPRECATION")
                telephony.listen(object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(callState: Int, phoneNumber: String?) = update(callState, phoneNumber.orEmpty())
                }, PhoneStateListener.LISTEN_CALL_STATE)
            }
            registered = true
        } catch (error: Exception) {
            Log.w("PhoneCalls", "cannot listen to the call state: ${error.javaClass.simpleName}")
        }
    }

    private fun update(callState: Int, incoming: String) {
        state = when (callState) {
            TelephonyManager.CALL_STATE_RINGING -> State.RINGING
            TelephonyManager.CALL_STATE_OFFHOOK -> State.OFFHOOK
            else -> State.IDLE
        }
        if (incoming.isNotEmpty()) number = incoming
        if (state == State.IDLE) number = ""
        if (state == State.OFFHOOK) { if (offhookSince == 0L) offhookSince = android.os.SystemClock.elapsedRealtime() } else offhookSince = 0L
        publish()
    }

    /** Una chiamata finta (Impostazioni > Prova): [callState] è IDLE, RINGING o OFFHOOK; solo la scheda sull'auto, niente chiamata vera. */
    fun simulate(callState: State, number: String, name: String) {
        state = callState
        this.number = if (callState == State.IDLE) "" else number
        offhookSince = if (callState == State.OFFHOOK) android.os.SystemClock.elapsedRealtime() else 0L
        live.value = Status(callState, this.number, if (callState == State.IDLE) "" else name)
    }

    private fun publish() {
        val app = appContext
        val n = number
        val name = if (app != null && n.isNotEmpty() && granted(app, Manifest.permission.READ_CONTACTS)) nameOf(app, n) else ""
        live.value = Status(state, n, name)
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
        if (!granted(context, Manifest.permission.ANSWER_PHONE_CALLS)) false
        else context.getSystemService(TelecomManager::class.java)?.endCall() == true
    } catch (_: SecurityException) {
        false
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
