package com.fcaronte.aabrowser

import android.Manifest
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.ui.MainScreen
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.web.SitePermissions
import com.fcaronte.aabrowser.web.WebLocation
import android.content.res.Configuration
import androidx.lifecycle.Lifecycle

class MainActivity : ComponentActivity() {

    private val permissionRequestCode = 1005

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.AppTheme)
        super.onCreate(savedInstanceState)

        AppSettings.init(applicationContext)
        if (!AppSettings.onboardingCompleted.value) {
            startActivity(Intent(this, WelcomeActivity::class.java))
            finish()
            return
        }

        enableEdgeToEdge()

        // Una Main nuova: se è per la ripresa lo dice più sotto, prima che disegni le schede
        com.fcaronte.aabrowser.ui.MainResume.phoneForResumeOnly.value = false

        setContent {
            MainScreen()
        }

        // Solo al primo avvio dell'activity: ricreata (rotazione) ripeterebbe il comando
        if (savedInstanceState == null) handleVoiceSearch(intent)

        // Prova: alla riconnessione il servizio multimediale apre questa schermata sullo schermo del telefono
        // (la stessa WebView che già suona in background) e la rimanda subito dietro. Android 10+ può rifiutare
        // un avvio dallo sfondo: il rifiuto resta nel log di sistema, qui si vede solo se l'apertura è arrivata
        if (intent?.getBooleanExtra(EXTRA_RESUME_BEHIND, false) == true || com.fcaronte.aabrowser.ui.MainResume.consumeBehind()) {
            Log.i(RESUME_TAG, "Phone screen opened for the media resume: sending it behind")
            com.fcaronte.aabrowser.ui.MainResume.phoneForResumeOnly.value = true
            scheduleMoveToBack()
        }

        // Tasto rapido «Impostazioni» (pressione prolungata sull'icona dell'app): l'extra dello shortcut è
        // sempre una stringa, quindi si controlla la presenza (hasExtra), non getBooleanExtra
        if (intent?.hasExtra(EXTRA_OPEN_SETTINGS) == true) {
            com.fcaronte.aabrowser.ui.MainSettingsShortcut.request()
        }

        checkAndRequestAppPermissions()
    }

    // Finestrella chiusa dalla sua X: la schermata è ferma (CREATED), non torna davanti
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        com.fcaronte.aabrowser.ui.PhonePip.changed(
            isInPictureInPictureMode, closedByUser = lifecycle.currentState == Lifecycle.State.CREATED
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceSearch(intent)
        if (intent.getBooleanExtra(EXTRA_RESUME_BEHIND, false) || com.fcaronte.aabrowser.ui.MainResume.consumeBehind()) {
            Log.i(RESUME_TAG, "Phone screen brought up for the media resume: sending it behind")
            // La Main era già aperta: la sua ripresa non parte da sola, la si chiede
            com.fcaronte.aabrowser.ui.MainResume.request()
            scheduleMoveToBack()
        }
        if (intent.hasExtra(EXTRA_OPEN_SETTINGS)) {
            com.fcaronte.aabrowser.ui.MainSettingsShortcut.request()
        }
    }

    private var resumeBehindStartedAt = 0L
    private var resumeBehindRunning = false

    /**
     * La Main si apre sul telefono solo per riprendere ciò che suonava (alla riconnessione con Android Auto), poi torna dietro. Prima
     * tornava dietro subito (nel log: 35 ms dopo): ferma, la Compose non disegna e la pagina non viene nemmeno creata, quindi la
     * ripresa partiva solo aprendo l'app. Ora resta finché non suona (al massimo [RESUME_BEHIND_MAX_MS]). Se il telefono è bloccato o a
     * schermo spento si mostra sopra il blocco con la luminosità al minimo (quasi nera); se lo si sta usando non si tocca niente.
     */
    private fun scheduleMoveToBack() {
        val now = SystemClock.elapsedRealtime()
        resumeBehindStartedAt = now
        if (resumeBehindRunning) return
        resumeBehindRunning = true
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        val dark = power?.isInteractive == false || keyguard?.isKeyguardLocked == true
        if (dark) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF }
        }
        Log.i(RESUME_TAG, "Phone screen kept for the media resume (locked or off=$dark)")
        val handler = Handler(Looper.getMainLooper())
        var playingSince = 0L
        handler.postDelayed(object : Runnable {
            override fun run() {
                val t = SystemClock.elapsedRealtime()
                if (com.fcaronte.aabrowser.mediaservice.CarMediaService.isBrowserPlaying()) {
                    if (playingSince == 0L) playingSince = t
                } else {
                    playingSince = 0L
                }
                val playing = playingSince != 0L && t - playingSince >= 1500L
                if (!playing && t - resumeBehindStartedAt < RESUME_BEHIND_MAX_MS) {
                    handler.postDelayed(this, 500L)
                    return
                }
                if (dark) {
                    setShowWhenLocked(false)
                    setTurnScreenOn(false)
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
                }
                resumeBehindRunning = false
                val moved = moveTaskToBack(true)
                // Rimasta davanti: l'utente la vede, servono tutte le schede
                if (!moved) com.fcaronte.aabrowser.ui.MainResume.phoneForResumeOnly.value = false
                Log.i(RESUME_TAG, "Phone screen sent behind: $moved (playing=$playing)")
            }
        }, 1000L)
    }

    // Un tocco durante la ripresa: l'utente sta usando questa schermata, servono tutte le schede. Non onUserInteraction:
    // scatta anche quando la schermata va dietro
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        com.fcaronte.aabrowser.ui.MainResume.phoneForResumeOnly.value = false
        com.fcaronte.aabrowser.voice.ResumeGate.phoneTouched()
        return super.dispatchTouchEvent(event)
    }

    // "Ok Google, metti … su AABrowser" sul telefono, sui sistemi che aprono l'app con l'intent invece di usare la
    // sessione media (CarMediaService). Il comando aspetta che la Main sia pronta (VoiceCommandRouter)
    private fun handleVoiceSearch(intent: Intent?) {
        if (intent?.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        VoiceCommandRouter.fromAssistant(intent.getStringExtra(SearchManager.QUERY))
    }

    override fun onResume() {
        super.onResume()
        AppSettings.enableWeatherByDefaultIfLocationGranted(this)
        com.fcaronte.aabrowser.direct.DirectModeService.promoteMic(this)
        // Riportata avanti dalla shell (un'app già aperta riceve solo il suo task davanti, senza un nuovo intento): ripresa e ritorno dietro
        if (com.fcaronte.aabrowser.ui.MainResume.consumeBehind()) {
            Log.i(RESUME_TAG, "Phone screen brought to the front by the shell for the media resume")
            com.fcaronte.aabrowser.ui.MainResume.request()
            scheduleMoveToBack()
        } else if (!resumeBehindRunning) {
            // Portata davanti dall'utente (non è la ripresa): si caricano tutte le schede
            com.fcaronte.aabrowser.ui.MainResume.phoneForResumeOnly.value = false
        }
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Posizione per i siti: dopo quella precisa chiede subito "Consenti sempre" (serve in auto)
        WebLocation.onPermissionResult(this, requestCode)
        // I siti che aspettavano questo permesso ora possono chiederlo (schede della Main)
        SitePermissions.onPhonePermissionsAnswered()
    }

    private fun checkAndRequestAppPermissions() {
        val permissionsToRequest = mutableListOf<String>()

        // 1. Permesso Notifiche (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // 2. Posizione approssimativa (per il meteo senza GPS ad alta precisione)
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

        // 3. Microfono (per la ricerca vocale)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }

        // 4. Rete locale (Android 17+): senza, le pagine non raggiungono gli IP di casa (Home Assistant,
        //    Proxmox, proxy). Si può chiedere solo dal telefono: in auto il sistema non mostra la richiesta
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            if (checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.ACCESS_LOCAL_NETWORK)
            }
        }

        // Se c'è almeno un permesso mancante, li chiede tutti insieme con un unico popup di sistema
        if (permissionsToRequest.isNotEmpty()) {
            requestPermissions(permissionsToRequest.toTypedArray(), permissionRequestCode)
        }
    }

    companion object {
        /** Alla riconnessione, con "Riproduzione automatica media": apri e rimanda subito dietro. */
        const val EXTRA_RESUME_BEHIND = "com.fcaronte.aabrowser.RESUME_BEHIND"

        /** Tasto rapido «Impostazioni» (pressione prolungata sull'icona dell'app, [R.xml.shortcuts]). */
        const val EXTRA_OPEN_SETTINGS = "com.fcaronte.aabrowser.OPEN_SETTINGS"

        private const val RESUME_TAG = "ResumePoint"
        private const val RESUME_BEHIND_MAX_MS = 25_000L
    }

}