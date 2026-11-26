package com.fcaronte.aabrowser.phone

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

    class Entry(val name: String, val number: String, val time: Long, val type: Int)

    class Contact(val name: String, val number: String)

    val permissions: Array<String> = arrayOf(
        Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
    )

    fun missing(context: Context): List<String> = permissions.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ stato

    @Volatile
    private var state = State.IDLE

    @Volatile
    private var number = ""
    private var registered = false

    /** Comincia ad ascoltare lo stato del telefono (serve READ_PHONE_STATE; il numero chiede anche READ_CALL_LOG). */
    @Synchronized
    fun start(context: Context) {
        if (registered || !granted(context, Manifest.permission.READ_PHONE_STATE)) return
        val app = context.applicationContext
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
    fun call(context: Context, target: String): Boolean {
        val clean = target.filter { it.isDigit() || it in "+*#" }
        if (clean.isEmpty() || clean.length > 32 || !granted(context, Manifest.permission.CALL_PHONE)) return false
        return try {
            context.startActivity(Intent(Intent.ACTION_CALL, Uri.fromParts("tel", clean, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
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
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.TYPE),
                null, null, "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < limit) {
                    result.add(Entry(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(), cursor.getLong(2), cursor.getInt(3)))
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    fun contacts(context: Context, query: String, limit: Int = 20): List<Contact> {
        if (!granted(context, Manifest.permission.READ_CONTACTS) || query.isBlank()) return emptyList()
        val result = ArrayList<Contact>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%${query.trim()}%"),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < limit) {
                    result.add(Contact(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty()))
                }
            }
        } catch (_: Exception) {
        }
        return result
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
