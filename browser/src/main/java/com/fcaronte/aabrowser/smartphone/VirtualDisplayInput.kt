package com.fcaronte.aabrowser.smartphone
import com.fcaronte.aabrowser.smartphone.VirtualDisplayService.Companion.TAG
import com.fcaronte.aabrowser.smartphone.VirtualDisplayService.Companion.TRUSTED
import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.UiAutomation
import android.content.Context
import android.os.Build
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Keyboard policy, orientation lock and UiAutomation helpers of the shell service. */

/**
 * Il display non ruota mai per un'app: un'app solo verticale lo girava (270°) e la superficie orizzontale
 * dell'auto mostrava il display rimpicciolito in una colonna, con i tocchi nei posti sbagliati. Così l'app resta
 * dritta, a tutta altezza, in una colonna al centro. Ognuna delle tre impostazioni basta su Android 14; tutte
 * sono facoltative (servono SET_ORIENTATION, che la shell ha).
 */
internal fun VirtualDisplayService.keepOrientation(displayId: Int): String {
    val wm = try {
        windowManager()
    } catch (error: Throwable) {
        Log.i(TAG, "orientation: no window manager: ${describe(error)}")
        return "no-window-manager"
    }
    val int = Int::class.javaPrimitiveType
    val boolean = Boolean::class.javaPrimitiveType
    val applied = StringBuilder()
    for (method in wm.javaClass.methods) {
        val p = method.parameterTypes
        try {
            when (method.name) {
                // Android 12+: (displayId, ignore)
                "setIgnoreOrientationRequest" -> if (p.size == 2 && p[0] == int && p[1] == boolean) {
                    method.invoke(wm, displayId, true)
                    applied.append("ignore-requests ")
                }
                // Android 10+: (displayId, FIXED_TO_USER_ROTATION_ENABLED = 2)
                "setFixedToUserRotation" -> if (p.size == 2 && p[0] == int && p[1] == int) {
                    method.invoke(wm, displayId, 2)
                    applied.append("fixed-to-user ")
                }
                // (displayId, rotation), su 14+ anche il chiamante
                "freezeDisplayRotation" -> when {
                    p.size == 2 && p[0] == int && p[1] == int -> {
                        method.invoke(wm, displayId, 0)
                        applied.append("rotation-0 ")
                    }
                    p.size == 3 && p[0] == int && p[1] == int && p[2] == String::class.java -> {
                        method.invoke(wm, displayId, 0, "CarWeb")
                        applied.append("rotation-0 ")
                    }
                }
            }
        } catch (error: Throwable) {
            Log.i(TAG, "orientation ${method.name}: ${describe(error)}")
            applied.append("${method.name}-failed ")
        }
    }
    return applied.toString().trim().ifEmpty { "nothing" }
}

/**
 * Dove si apre la tastiera del display (criterio IME, come `scrcpy --display-ime-policy`): LOCAL sul display stesso
 * (l'auto), FALLBACK_DISPLAY sullo schermo del telefono. Serve un display fidato; se è rifiutato il display funziona
 * lo stesso e la tastiera resta sul telefono.
 */
internal fun VirtualDisplayService.applyKeyboardPolicy(displayId: Int, onDisplay: Boolean): String {
    val entry = entries[displayId] ?: return "no-display"
    if (entry.flags and TRUSTED == 0) return "not-trusted"
    return try {
        val wm = windowManager()
        val int = Int::class.javaPrimitiveType
        if (Build.VERSION.SDK_INT >= 31) {
            // DISPLAY_IME_POLICY_LOCAL = 0, DISPLAY_IME_POLICY_FALLBACK_DISPLAY = 1
            wm.javaClass.getMethod("setDisplayImePolicy", int, int).invoke(wm, displayId, if (onDisplay) 0 else 1)
        } else {
            wm.javaClass.getMethod("setShouldShowIme", int, Boolean::class.javaPrimitiveType).invoke(wm, displayId, onDisplay)
        }
        Log.i(TAG, "keyboard of display $displayId opens ${if (onDisplay) "on it" else "on the phone"}")
        if (onDisplay) "on-display" else "on-phone"
    } catch (error: Throwable) {
        Log.i(TAG, "keyboard stays on the phone: ${describe(error)}")
        "refused"
    }
}

internal fun VirtualDisplayService.hasKeyboard(windows: List<AccessibilityWindowInfo>?): Boolean =
    windows?.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } == true

/** Il campo di testo con il focus di input nelle finestre del display, dalla più in alto. */
internal fun VirtualDisplayService.focusedField(windows: List<AccessibilityWindowInfo>?): AccessibilityNodeInfo? {
    windows ?: return null
    for (window in windows) {
        val root = window.root ?: continue
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) return focused
    }
    return null
}

@SuppressLint("PrivateApi", "SoonBlockedPrivateApi")
internal fun VirtualDisplayService.connectAutomation(): UiAutomation {
    val thread = a11yThread ?: HandlerThread("carweb-a11y").also {
        it.start()
        a11yThread = it
    }
    val connectionClass = Class.forName("android.app.IUiAutomationConnection")
    val connection = Class.forName("android.app.UiAutomationConnection").getDeclaredConstructor().newInstance()
    val automation: UiAutomation = try {
        // (Looper, connessione): da Android 7 a 17, sul nostro thread
        UiAutomation::class.java.getDeclaredConstructor(Looper::class.java, connectionClass)
            .apply { isAccessible = true }.newInstance(thread.looper, connection)
    } catch (_: NoSuchMethodException) {
        UiAutomation::class.java.getDeclaredConstructor(Context::class.java, connectionClass)
            .apply { isAccessible = true }.newInstance(context, connection)
    }
    UiAutomation::class.java.getDeclaredMethod("connect", Int::class.javaPrimitiveType)
        .apply { isAccessible = true }
        .invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    val info = automation.serviceInfo
    info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
            AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
    automation.serviceInfo = info
    return automation
}

@SuppressLint("PrivateApi", "SoonBlockedPrivateApi") // gira nel processo della shell (Shizuku), come connectAutomation
internal fun VirtualDisplayService.disconnectAutomation(automation: UiAutomation?) {
    automation ?: return
    try {
        UiAutomation::class.java.getDeclaredMethod("disconnect").apply { isAccessible = true }.invoke(automation)
    } catch (error: Throwable) {
        Log.i(TAG, "accessibility disconnect: ${describe(error)}")
    }
}

/** Un tocco di dito nel punto (x, y) in pixel del display. */
internal fun VirtualDisplayService.tap(displayId: Int, x: Int, y: Int) {
    val entry = synchronized(this) { entries[displayId] } ?: return
    val properties = arrayOf(MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
    })
    val coords = arrayOf(MotionEvent.PointerCoords().apply {
        this.x = x.coerceIn(0, entry.width - 1).toFloat()
        this.y = y.coerceIn(0, entry.height - 1).toFloat()
        pressure = 1f
        size = 1f
    })
    val downTime = SystemClock.uptimeMillis()
    for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        inject(event, displayId)
        event.recycle()
        if (action == MotionEvent.ACTION_DOWN) SystemClock.sleep(60)
    }
}

// ------------------------------------------------------------------ telefono
