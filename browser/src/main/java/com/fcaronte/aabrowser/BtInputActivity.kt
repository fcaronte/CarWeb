package com.fcaronte.aabrowser

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.input.PhoneTrackpad

/**
 * La schermata del telefono che comanda lo schermo dell'auto (Impostazioni o tasto rapido dell'icona, solo dal telefono): tutto
 * lo schermo fa da trackpad ([PhoneTrackpad]), e in più riceve un mouse e una tastiera Bluetooth. Un mouse o una tastiera
 * collegati al telefono mandano i loro eventi all'app che ha lo schermo davanti, e con Android Auto in uso davanti non c'è
 * CarWeb: serve questa schermata, aperta e lasciata sul telefono. Finché è in primo piano cattura il puntatore (movimenti
 * relativi, pulsanti, rotellina: `requestPointerCapture`) e i tasti, e li passa a [BtInputRouter], che li manda alla Main o
 * alla Wide, quale delle due è davanti sull'auto.
 *
 * Nera e a luminosità bassa come la schermata di attesa, tiene lo schermo acceso e dice quale schermo dell'auto riceve. Si usa
 * senza guardarla: clic, Indietro e home si sentono con una vibrazione. Si esce con Indietro o con il pulsante Chiudi; quando
 * la scritta è sparita, un dito tenuto fermo la fa rivedere. Finché esiste c'è anche una notifica: toccandola si torna qui
 * (se si è andati nella home), il suo tasto Chiudi la chiude senza tornarci.
 */
class BtInputActivity : ComponentActivity() {

    private lateinit var root: FrameLayout
    private lateinit var status: TextView
    private lateinit var column: LinearLayout
    private lateinit var buttons: LinearLayout
    private lateinit var trackpad: PhoneTrackpad
    private var strings: Context? = null

    // Il tasto Chiudi della notifica
    private val closeRequest = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            finish()
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            val text = strings ?: return
            val front = BtInputRouter.frontLabel()
            status.text = if (front != null) text.getString(R.string.bt_input_on, front) else text.getString(R.string.bt_input_off)
            status.setTextColor(if (front != null) ON_COLOR else OFF_COLOR)
            root.postDelayed(this, STATUS_MS)
        }
    }

    // Dopo qualche secondo senza toccare la scritta sparisce e la luminosità scende: lo schermo è tutto nero, come un telefono
    // bloccato, ma acceso e in ascolto (con lo schermo spento il sistema non dà gli eventi a nessuna app). Un tocco la riporta
    private val goBlack = Runnable {
        column.animate().alpha(0f).setDuration(FADE_MS).start()
        // Invisibile non si deve poter premere: il dito che fa da trackpad passa anche di lì
        buttons.visibility = View.INVISIBLE
        setBrightness(BLACK_BRIGHTNESS)
    }

    private fun setBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    private fun showText() {
        column.animate().cancel()
        column.alpha = 1f
        buttons.visibility = View.VISIBLE
        setBrightness(BRIGHTNESS)
        root.removeCallbacks(goBlack)
        root.postDelayed(goBlack, BLACK_AFTER_MS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Si vede anche sopra il blocco schermo: il telefono può restare bloccato, la schermata nera sta davanti e cattura
        setShowWhenLocked(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Luminosità bassa, qualunque sia quella scelta: il telefono resta acceso per ore e la schermata è quasi tutta nera
        setBrightness(BRIGHTNESS)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finish()
            }
        })

        val text = AppLocale.wrap(this)
        strings = text
        val density = resources.displayMetrics.density
        trackpad = PhoneTrackpad(density)
        fun button(value: Int, action: () -> Unit) = Button(this).apply {
            this.text = text.getString(value)
            setOnClickListener { action() }
        }
        buttons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            // «Avvia»: chi conosce già i gesti va subito allo schermo nero, senza aspettare che la scritta sparisca da sola
            addView(button(R.string.bt_input_start) {
                root.removeCallbacks(goBlack)
                goBlack.run()
            })
            addView(button(R.string.close_button) { finish() })
        }
        fun label(value: String, size: Float, color: Int, top: Int = 0) = TextView(this).apply {
            this.text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            setPadding((24 * density).toInt(), (top * density).toInt(), (24 * density).toInt(), 0)
        }
        status = label("", 20f, OFF_COLOR, top = 14)
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val wrap = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(label(text.getString(R.string.bt_input_title), 26f, TITLE_COLOR), wrap)
            addView(status, wrap)
            addView(label(text.getString(R.string.bt_input_hint), 15f, HINT_COLOR, top = 18), wrap)
            addView(
                buttons,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = (24 * density).toInt()
                }
            )
        }

        // La vista che cattura il puntatore: deve avere il focus, e riceve tutti i movimenti, i pulsanti e la rotellina
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setOnCapturedPointerListener { _, event -> BtInputRouter.onPointer(event) }
            setOnTouchListener { _, event ->
                onTrackpad(event)
                true
            }
            // Un dito che parte dal bordo non deve valere come il gesto Indietro del telefono
            addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    view.systemGestureExclusionRects = listOf(Rect(0, 0, view.width, view.height))
                }
            }
        }
        setContentView(root)
        ContextCompat.registerReceiver(this, closeRequest, IntentFilter(ACTION_CLOSE), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        unregisterReceiver(closeRequest)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    // Senza il permesso delle notifiche non compare niente: si esce con Indietro o col pulsante Chiudi
    private fun showNotification() {
        val text = strings ?: return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, text.getString(R.string.bt_input_title), NotificationManager.IMPORTANCE_LOW)
        )
        val back = PendingIntent.getActivity(
            this, 0, Intent(this, BtInputActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val closeIt = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_CLOSE).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_car)
                .setContentTitle(text.getString(R.string.bt_input_title))
                .setContentText(text.getString(R.string.bt_input_notification))
                .setContentIntent(back)
                .addAction(0, text.getString(R.string.close_button), closeIt)
                .setOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
        )
    }

    private fun onTrackpad(event: MotionEvent) {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> PhoneTrackpad.Action.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> PhoneTrackpad.Action.FINGER_DOWN
            MotionEvent.ACTION_MOVE -> PhoneTrackpad.Action.MOVE
            MotionEvent.ACTION_POINTER_UP -> PhoneTrackpad.Action.FINGER_UP
            MotionEvent.ACTION_UP -> PhoneTrackpad.Action.UP
            MotionEvent.ACTION_CANCEL -> PhoneTrackpad.Action.CANCEL
            else -> return
        }
        val leaving = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val points = (0 until event.pointerCount).filter { it != leaving }.map { event.getX(it) to event.getY(it) }
        trackpad.handle(action, points, event.eventTime).forEach(::perform)
    }

    private fun perform(gesture: PhoneTrackpad.Gesture) {
        when (gesture) {
            is PhoneTrackpad.Gesture.Move -> BtInputRouter.padMove(gesture.dx, gesture.dy)
            is PhoneTrackpad.Gesture.Scroll -> BtInputRouter.padScroll(gesture.horizontal, gesture.vertical)
            PhoneTrackpad.Gesture.Click -> if (BtInputRouter.padClick()) vibrate(HapticFeedbackConstants.KEYBOARD_TAP)
            PhoneTrackpad.Gesture.DragStart -> if (BtInputRouter.padDragStart()) vibrate(HapticFeedbackConstants.LONG_PRESS)
            PhoneTrackpad.Gesture.DragEnd -> BtInputRouter.padDragEnd()
            PhoneTrackpad.Gesture.Back ->
                if (BtInputRouter.padShortcut(BtInput.Shortcut.BACK)) vibrate(HapticFeedbackConstants.LONG_PRESS)

            // Due colpi, per distinguerla da Indietro senza guardare
            PhoneTrackpad.Gesture.Home -> if (BtInputRouter.padShortcut(BtInput.Shortcut.HOME)) {
                vibrate(HapticFeedbackConstants.LONG_PRESS)
                root.postDelayed({ vibrate(HapticFeedbackConstants.LONG_PRESS) }, SECOND_BUZZ_MS)
            }

            PhoneTrackpad.Gesture.Hold -> showText()
        }
    }

    private fun vibrate(kind: Int) {
        root.performHapticFeedback(kind)
    }

    override fun onResume() {
        super.onResume()
        BtInputRouter.startCapture()
        showNotification()
        root.postDelayed(refresh, 0)
        showText()
        capture()
    }

    override fun onPause() {
        root.removeCallbacks(refresh)
        root.removeCallbacks(goBlack)
        root.releasePointerCapture()
        BtInputRouter.stopCapture()
        super.onPause()
    }

    // Il sistema dà la cattura del puntatore solo a una finestra con il focus: si chiede ogni volta che lo si riprende
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            capture()
        } else {
            root.releasePointerCapture()
        }
    }

    // A tutto schermo: lo scorrimento dal basso o dai bordi muove il puntatore invece di portare fuori
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun capture() {
        root.post {
            root.requestFocus()
            root.requestPointerCapture()
        }
    }

    // Un tocco riprova a catturare il mouse, se il sistema l'ha tolto. La scritta non torna: il tocco fa da trackpad
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !root.hasPointerCapture()) capture()
        return super.dispatchTouchEvent(event)
    }

    // I tasti della tastiera vanno all'auto, tranne quelli del telefono (Indietro, volume, multimedia: BtInput.forwardable)
    @SuppressLint("RestrictedApi") // super.dispatchKeyEvent: falso positivo noto di androidx.core
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (BtInputRouter.onKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private companion object {
        const val CHANNEL_ID = "trackpad"
        const val NOTIFICATION_ID = 7340
        const val ACTION_CLOSE = "com.fcaronte.aabrowser.CLOSE_TRACKPAD"
        const val STATUS_MS = 500L
        const val BRIGHTNESS = 0.2f
        const val BLACK_BRIGHTNESS = 0.02f
        const val BLACK_AFTER_MS = 8_000L
        const val FADE_MS = 800L
        const val SECOND_BUZZ_MS = 150L
        val TITLE_COLOR = Color.argb(230, 255, 255, 255)
        val HINT_COLOR = Color.argb(180, 255, 255, 255)
        val ON_COLOR = Color.rgb(138, 180, 248)
        val OFF_COLOR = Color.argb(200, 255, 190, 120)
    }
}
