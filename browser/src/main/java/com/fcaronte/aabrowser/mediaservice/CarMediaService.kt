package com.fcaronte.aabrowser.mediaservice

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.KeyEvent
import androidx.car.app.connection.CarConnection
import androidx.core.content.IntentCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.media.MediaBrowserServiceCompat
import com.fcaronte.aabrowser.CarService
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.utils.fetchWeather
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

@Suppress("DEPRECATION")
class CarMediaService : MediaBrowserServiceCompat() {
    internal var mCarmedianotificationmanager: CarMediaNotificationManager? = null
    internal var mMediasessioncompat: MediaSessionCompat? = null
    internal var mMediacontrollercompat: MediaControllerCompat? = null
    private lateinit var audioManager: AudioManager
    private var focusRequest: AudioFocusRequest? = null

    var showingWeather = true
    var isUserPaused = false

    // Stato e tasti mostrati nella notifica. La posizione arriva ogni mezzo secondo e non va ripubblicata:
    // oltre 5 aggiornamenti al secondo il sistema li scarta, compresi quelli con titolo e copertina nuovi
    private var notifiedState = -1
    private var notifiedActions = -1L

    val serviceScope = CoroutineScope(Dispatchers.Main)
    internal var weatherCheckJob: Job? = null
    private var resumeGuardJob: Job? = null
    internal val settingsPreferences by lazy {
        getSharedPreferences("aa_browser_settings", MODE_PRIVATE)
    }
    // Meteo acceso o spento dalle impostazioni: spento toglie subito scheda e notifica
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "weather_widget_enabled") {
            serviceScope.launch {
                checkAndUpdateWeatherMetadata()
                updateNotification()
            }
        } else if (key == PLAYER_CARD_OPENS_MAIN) {
            applyPlayerCardTarget()
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {}
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {}
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {}
            AudioManager.AUDIOFOCUS_GAIN -> {}
        }
    }

    private var connectivityManager: android.net.ConnectivityManager? = null
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null

    // Il servizio resta vivo tra un viaggio e l'altro, e con lui la pausa (di Android Auto anche allo spegnimento
    // dell'auto): al viaggio dopo il meteo restava nascosto finché "Esci" non chiudeva il processo.
    // Il meteo c'è solo in auto: il servizio parte anche sul telefono (la Main si collega a ogni scheda) e il meteo
    // restava lì, con la sua notifica, anche fuori dall'auto. null = collegamento non ancora noto (servizio appena creato)
    private var carConnectionType: LiveData<Int>? = null
    private var wasConnectedToCar: Boolean? = null
    private val carConnectionObserver = Observer<Int> { type ->
        // Android Auto collegato a CarWeb stessa non è un'auto
        if (com.fcaronte.aabrowser.direct.OwnHeadUnit.active()) return@Observer
        val connected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
        val wasConnected = wasConnectedToCar
        wasConnectedToCar = connected
        if (connected && wasConnected != true) onNewCarConnection()
        else if (!connected && wasConnected == true) onCarDisconnected()
        else if (!connected && wasConnected == null && assumedInCar) {
            // Android Auto aveva chiesto il player ma non c'è nessuna auto: via il meteo supposto
            assumedInCar = false
            androidAutoAskedInCar = false
            checkAndUpdateWeatherMetadata()
            updateNotification()
        }
    }

    // Android Auto che chiede il player appena nato il processo (dopo un'installazione o un arresto) arriva PRIMA che il collegamento
    // all'auto sia noto: con «non in auto» la scheda restava vuota e Android Auto non chiedeva più (registri del 20-21/12/2026: il player
    // compariva solo quando il collegamento era già noto, per questo «a volte sì, a volte no»). Finché il collegamento non è noto, una
    // richiesta di Android Auto vale come «in auto»; appena è noto vale quello vero.
    private var assumedInCar = false

    internal fun isInCar(): Boolean = wasConnectedToCar == true || insideDirect() || (wasConnectedToCar == null && assumedInCar)

    // Android Auto dentro CarWeb sullo schermo della modalità diretta: per il player è un'auto (scheda anche a musica ferma),
    // ma non per la ripresa automatica, che la fa già CarWeb
    private var wasInsideDirect = false

    private fun insideDirect(): Boolean =
        com.fcaronte.aabrowser.direct.DirectState.active.value && com.fcaronte.aabrowser.direct.OwnHeadUnit.linked()

    private fun onOwnHeadUnitChanged() {
        if (mMediasessioncompat == null) return
        val inside = insideDirect()
        if (inside == wasInsideDirect) return
        wasInsideDirect = inside
        com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "player: Android Auto inside CarWeb on the car screen=$inside")
        checkAndUpdateWeatherMetadata()
        updateNotification()
    }

    /** Collegamento all'auto (anche col servizio appena creato in auto): se non sta suonando niente si torna al meteo. */
    private fun onNewCarConnection() {
        val state = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
        AppLog.d(TAG, "New car connection (playback state=$state)")
        com.fcaronte.aabrowser.car.MainHandOver.noteCarConnected()
        watchPlayerAsked()
        com.fcaronte.aabrowser.utils.StartupClock.carConnected()
        // Con CarWebWide già davanti la ripresa è sua: l'ha già fatta (il collegamento può arrivare dopo la sua apertura) o la sta
        // per fare. Riarmare il cancello e aprire la finestra nascosta la faceva fare due volte
        val wideInFront = com.fcaronte.aabrowser.car.WideScreen.isWideResumed
        // Nuovo collegamento: la ripresa automatica può ripartire (una sola schermata la fa)
        if (!wideInFront) com.fcaronte.aabrowser.voice.ResumeGate.reset()
        com.fcaronte.aabrowser.ui.WideMirror.reset()
        MediaSessionManager.resumingForWide(null)
        // Prova: con "Riproduzione automatica media" la pagina ricordata si apre sullo schermo del telefono,
        // rimandata subito dietro. Android 10+ può rifiutare l'avvio dallo sfondo: il rifiuto è nel log di sistema.
        // Si apre sempre se c'è una pagina da riprendere (anche se il video è già suonando).
        // Con la Main già sull'auto no: il «collegamento» arriva anche quando è l'apertura della Main a far ripartire il servizio, e
        // una seconda Main (finestra nascosta o telefono) caricava la stessa pagina: le due si toglievano l'audio a vicenda
        // (registro dell'11/12/2026)
        if (com.fcaronte.aabrowser.MainCarActivity.isOnScreen()) {
            com.fcaronte.aabrowser.utils.StartupClock.note("resume: the Main is already on the car screen")
        } else if (wideInFront) {
            com.fcaronte.aabrowser.utils.StartupClock.note("resume: CarWebWide is on screen, it resumes by itself")
        } else {
            openPhoneScreenForResume()
        }
        resumeGuardJob?.cancel()
        resumeGuardJob = if (hasMediaToResume()) startResumeGuard() else null
        if (isPlayingState(state)) return
        isUserPaused = false
        showingWeather = true
        checkAndUpdateWeatherMetadata()
    }

    private var askedCheckJob: Job? = null

    /**
     * Dopo un'installazione (o un aggiornamento) con l'auto collegata Android Auto non chiede più il player: la scheda e il meteo
     * restano vuoti finché «Esci» non riavvia l'app (registri del 20-21/12/2026). Se in auto Android Auto non ha chiesto niente
     * entro [ASKED_WAIT_MS], il player è acceso e non suona niente, l'app si riavvia da sola, come «Esci», al massimo una volta
     * ogni [ASKED_RESTART_GAP_MS] (altrimenti, se Android Auto non chiedesse mai, si riavvierebbe all'infinito).
     */
    private fun watchPlayerAsked() {
        askedCheckJob?.cancel()
        askedCheckJob = serviceScope.launch {
            kotlinx.coroutines.delay(ASKED_WAIT_MS)
            val enabled = getSharedPreferences("aa_browser_settings", MODE_PRIVATE).getBoolean("media_player_enabled", true)
            val state = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
            if (!isInCar() || androidAutoAskedInCar || !enabled || isPlayingState(state) || appOnPlayer != null) return@launch
            val prefs = getSharedPreferences("player_restart", MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val last = prefs.getLong("last", 0L)
            if (now - last in 0 until ASKED_RESTART_GAP_MS) {
                com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "player: Android Auto has not asked, restarted already ${(now - last) / 1000} s ago: not again")
                return@launch
            }
            prefs.edit().putLong("last", now).commit()
            com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "player: Android Auto has not asked in ${ASKED_WAIT_MS / 1000} s: restarting the app")
            android.widget.Toast.makeText(applicationContext, getString(com.fcaronte.aabrowser.R.string.player_restarting), android.widget.Toast.LENGTH_LONG).show()
            kotlinx.coroutines.delay(1500)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    private fun hasMediaToResume(): Boolean {
        val prefs = getSharedPreferences("aa_browser_settings", MODE_PRIVATE)
        return prefs.getBoolean("autoplay_media", false) &&
            (prefs.getString("main_resume_url", "").orEmpty().isNotEmpty() || prefs.getString("wide_resume_url", "").orEmpty().isNotEmpty())
    }

    /**
     * Apre la Main del telefono con la pagina ricordata e la rimanda dietro (MainActivity legge l'extra).
     * Un PendingIntent della notifica multimediale è una delle eccezioni che Android lascia partire dallo sfondo:
     * se anche quello viene rifiutato, il log lo dice e si torna alla WebView nascosta.
     */
    private fun openPhoneScreenForResume() {
        val prefs = getSharedPreferences("aa_browser_settings", MODE_PRIVATE)
        val enabled = prefs.getBoolean("autoplay_media", false)
        // Anche la pagina che suonava nella Wide: la Main del telefono, dietro, la riprende e in auto si vede il player di Android Auto
        val saved = prefs.getString("main_resume_url", "").orEmpty().ifEmpty { prefs.getString("wide_resume_url", "").orEmpty() }
        if (!enabled || saved.isEmpty()) {
            Log.i(TAG, "Media resume: nothing to reopen (option=$enabled, saved=${saved.isNotEmpty()})")
            return
        }
        // Con Shizuku la apre la shell (nessun limite agli avvii dallo sfondo: Android 15+ rifiuta in silenzio un PendingIntent
        // mandato dall'app; nel log del 28/11 nessun «Phone screen» dopo «asked Android to open the phone screen»)
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(this) == com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) {
            com.fcaronte.aabrowser.ui.MainResume.markBehindRequested()
            com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.startOnPhone(
                this, android.content.ComponentName(this, com.fcaronte.aabrowser.MainActivity::class.java)
            ) { ok, message ->
                Log.i(TAG, "Media resume: the shell opened the phone screen: ${if (ok) "yes" else "NO ($message)"}")
                com.fcaronte.aabrowser.utils.StartupClock.note("resume: the shell opened the phone screen: ${if (ok) "yes" else "no"}")
                if (!ok) resumeWithoutShizuku()
            }
            return
        }
        resumeWithoutShizuku()
    }

    /** Senza Shizuku: la Main in una finestra nascosta dell'app ([ResumeHost]); se non parte, l'apertura dello schermo con il PendingIntent. */
    private fun resumeWithoutShizuku() {
        if (ResumeHost.start(this)) {
            Log.i(TAG, "Media resume: the Main resumes in a hidden window")
            com.fcaronte.aabrowser.utils.StartupClock.note("resume: hidden window started (no Shizuku)")
        } else {
            openWithPendingIntent()
        }
    }

    private fun openWithPendingIntent() {
        val open = Intent(this, com.fcaronte.aabrowser.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(com.fcaronte.aabrowser.MainActivity.EXTRA_RESUME_BEHIND, true)
        try {
            val creatorOptions = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                // Android 15+: anche chi CREA il PendingIntent deve dirlo
                creatorOptions.setPendingIntentCreatorBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            }
            val pending = PendingIntent.getActivity(
                this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                creatorOptions.toBundle()
            )
            val options = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= 34) {
                options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }
            pending.send(this, 0, null, null, null, null, options.toBundle())
            Log.i(TAG, "Media resume: asked Android to open the phone screen (it may refuse in silence: no Shizuku)")
        } catch (e: Exception) {
            Log.w(TAG, "Media resume: Android refused to open the phone screen: ${e.javaClass.simpleName} ${e.message}")
        }
    }

    /**
     * Auto scollegata: via il meteo e la notifica, anche di una pagina in pausa. Resta solo una pagina che suona
     * ancora sul telefono.
     */
    private fun onCarDisconnected() {
        androidAutoAskedInCar = false
        askedCheckJob?.cancel()
        weatherCheckJob?.cancel()
        resumeGuardJob?.cancel()
        ResumeHost.stop("the car disconnected")
        // Al prossimo viaggio la Main può aprirsi prima che il collegamento sia segnalato: la ripresa dev'essere già libera
        com.fcaronte.aabrowser.voice.ResumeGate.reset()
        endVoiceOverlay()
        val state = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
        AppLog.d(TAG, "Car disconnected (playback state=$state)")
        if (!isPlayingState(state)) {
            // Una sessione in pausa con metadati validi non va cancellata qui: Android Auto la userebbe come
            // candidata per la ripresa automatica al prossimo collegamento, e cancellarla la fa perdere a
            // favore di un'altra app che ha ancora una sessione valida (segnalato dall'utente, 04/12/2026,
            // punto 2: «parte in automatico un altro player invece di CarWeb»). showingWeather basta da solo a
            // far vedere il meteo invece di un player fermo, quando si è di nuovo in auto.
            if (state == PlaybackStateCompat.STATE_NONE) clearPlayer()
            showingWeather = true
            isUserPaused = false
        }
        updateNotification()
    }

    // Player vuoto: Android Auto non mostra schede vuote
    internal fun clearPlayer() {
        setSessionMetadata(MediaMetadataCompat.Builder().build())
        publishPlaybackState(
            PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
                .build()
        )
    }

    internal fun isPlayingState(state: Int): Boolean =
        state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING

    private fun registerNetworkCallback() {
        try {
            connectivityManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val builder = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    AppLog.d(TAG, "Network available, triggering weather check...")
                    serviceScope.launch {
                        checkAndUpdateWeatherMetadata()
                    }
                }
            }
            connectivityManager?.registerNetworkCallback(builder.build(), networkCallback!!)
        } catch (e: Exception) {
            AppLog.e(TAG, "Failed to register network callback: ${e.message}")
        }
    }

    private fun unregisterNetworkCallback() {
        try {
            if (connectivityManager != null && networkCallback != null) {
                connectivityManager?.unregisterNetworkCallback(networkCallback!!)
            }
        } catch (_: Exception) {}
    }

    override fun onCreate() {
        super.onCreate()

        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager

        mCarmedianotificationmanager = CarMediaNotificationManager()
        mCarmedianotificationmanager!!.setCarMediaService(this)
        mCarmedianotificationmanager!!.onCreate()

        val builder = PlaybackStateCompat.Builder()
        builder.setActions(
            PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_SEEK_TO or
                    VOICE_SEARCH_ACTIONS
        )
        builder.setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)

        mMediasessioncompat = MediaSessionCompat(this, "CarMediaService").apply {
            setCallback(MediaSessionCallback(this@CarMediaService))
            setActive(true)
            setPlaybackState(builder.build())
            setMetadata(MediaMetadataCompat.Builder().build())
        }

        mMediacontrollercompat = mMediasessioncompat!!.controller
        sessionToken = mMediasessioncompat!!.sessionToken
        runningService = WeakReference(this)
        applyPlayerCardTarget()

        settingsPreferences.registerOnSharedPreferenceChangeListener(settingsListener)
        registerNetworkCallback()
        carConnectionType = CarConnection(this).type.also { it.observeForever(carConnectionObserver) }
        // Il servizio può nascere a collegamento già aperto (lo chiede Android Auto stessa)
        wasInsideDirect = insideDirect()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        com.fcaronte.aabrowser.direct.OwnHeadUnit.listener = { main.post { onOwnHeadUnitChanged() } }
        checkAndUpdateWeatherMetadata()
        updateNotification()
    }

    fun requestAudioFocus(): Boolean {
        val playbackAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        focusRequest =
            AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(playbackAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()

        audioManager.requestAudioFocus(focusRequest!!)
        return true
    }

    private fun abandonAudioFocus() {
        focusRequest?.let {
            audioManager.abandonAudioFocusRequest(it)
        }
    }

    // Avviato con startForegroundService (Main in auto e servizio in primo piano): Android vuole startForeground anche
    // quando il player non ha niente da mostrare, altrimenti chiude l'app. In quel caso la notifica sparisce subito
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (playerNotification() == null) {
            mCarmedianotificationmanager?.getPlaceholderNotification()?.let { startForegroundWith(it) }
        }
        updateNotification()
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val currentState = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
        if (currentState != PlaybackStateCompat.STATE_PLAYING) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        if (runningService?.get() === this) runningService = null
        settingsPreferences.unregisterOnSharedPreferenceChangeListener(settingsListener)
        unregisterNetworkCallback()
        carConnectionType?.removeObserver(carConnectionObserver)
        com.fcaronte.aabrowser.direct.OwnHeadUnit.listener = null
        weatherCheckJob?.cancel()
        abandonAudioFocus()
        mCarmedianotificationmanager?.cancel()
        mCarmedianotificationmanager?.onDestroy()
        mCarmedianotificationmanager = null

        mMediasessioncompat?.let {
            it.setCallback(null)
            it.isActive = false
            it.release()
            mMediasessioncompat = null
        }
        mMediacontrollercompat = null
        super.onDestroy()
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot? {
        AppLog.d(TAG, "onGetRoot: client=$clientPackageName")

        // Riproduzione recente: il telefono la chiede per mostrare un player "da riprendere" anche fuori dall'auto.
        // Non c'è (una pagina web non riparte da lì) e la richiesta non deve toccare player e notifica
        if (rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true && clientPackageName != ANDROID_AUTO_PACKAGE) {
            AppLog.d(TAG, "onGetRoot: recent media not supported")
            return null
        }

        val prefs = getSharedPreferences("aa_browser_settings", MODE_PRIVATE)
        val mediaPlayerEnabled = prefs.getBoolean("media_player_enabled", true)
        // Chi chiede il player, per capire dai registri se Android Auto si collega (mai i nomi delle altre app)
        val client = when (clientPackageName) {
            ANDROID_AUTO_PACKAGE -> "Android Auto"
            packageName -> "CarWeb"
            else -> "another app"
        }
        com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "player: asked by $client, enabled=$mediaPlayerEnabled, inCar=${isInCar()}")
        if (clientPackageName == ANDROID_AUTO_PACKAGE && wasConnectedToCar == null && !insideDirect()) {
            assumedInCar = true
            com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "player: Android Auto asked before the car connection is known: counting it as in the car")
        }
        if (clientPackageName == ANDROID_AUTO_PACKAGE && isInCar()) androidAutoAskedInCar = true

        if (!mediaPlayerEnabled) {
            mMediasessioncompat?.isActive = false
            return BrowserRoot("root", null)
        }
        
        mMediasessioncompat?.isActive = true
        checkAndUpdateWeatherMetadata()
        updateNotification()
        return BrowserRoot("root", null)
    }

    // Ricerca dal browser media di Android Auto: non c'è un catalogo da cercare, solo la diagnosi
    override fun onSearch(query: String, extras: Bundle?, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        AppLog.d(VoiceCommandRouter.DEBUG_TAG, "onSearch from browser query=\"$query\"")
        super.onSearch(query, extras, result)
    }

    override fun onLoadChildren(
        parentMediaId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem?>?>
    ) {
        AppLog.d(TAG, "onLoadChildren: parentMediaId=$parentMediaId")
        
        val prefs = getSharedPreferences("aa_browser_settings", MODE_PRIVATE)
        val mediaPlayerEnabled = prefs.getBoolean("media_player_enabled", true)
        
        if (!mediaPlayerEnabled) {
            result.detach()
            return
        }
        
        mMediasessioncompat?.isActive = true
        // Una volta sola: ogni chiamata annulla il recupero del meteo già partito
        checkAndUpdateWeatherMetadata()
        updateNotification()

        val mediaItems = mutableListOf<MediaBrowserCompat.MediaItem?>()

        if ("root" == parentMediaId) {
            val description = MediaDescriptionCompat.Builder()
                .setMediaId("current_web_audio")
                .setTitle(getString(R.string.media_browser_title))
                .setSubtitle(getString(R.string.media_browser_subtitle))
                .build()

            mediaItems.add(
                MediaBrowserCompat.MediaItem(
                    description,
                    MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
                )
            )
        }

        result.sendResult(mediaItems)
    }

    override fun onCustomAction(action: String, extras: Bundle?, result: Result<Bundle?>) {
        AppLog.d(TAG, "onCustomAction: $action")
        if (mMediasessioncompat != null && extras != null) {
            extras.classLoader = MediaMetadataCompat::class.java.classLoader
            var update = false
            var cancel = false
            if (action == PLAYBACK_STATE_COMPAT) {
                val playbackStateCompat =
                    extras.getParcelable<PlaybackStateCompat?>("PlaybackStateCompat")
                val title = extras.getString("title")
                val artist = extras.getString("artist")
                AppLog.d(TAG, "onCustomAction PLAYBACK_STATE_COMPAT: state=${playbackStateCompat?.state}, title='$title', artist='$artist'")
                if (playbackStateCompat != null) {
                    if (playbackStateCompat.state != notifiedState || playbackStateCompat.actions != notifiedActions) {
                        notifiedState = playbackStateCompat.state
                        notifiedActions = playbackStateCompat.actions
                        update = true
                    }
                    cancel = (playbackStateCompat.state == PlaybackStateCompat.STATE_NONE)

                    publishPlaybackState(playbackStateCompat)

                    if (!title.isNullOrBlank()) {
                        showingWeather = false
                        // Il titolo del brano, non "In ascolto…": confrontato con quello sostituiva i metadati
                        // tenuti da parte con questi senza copertina, e finito l'ascolto la copertina spariva
                        val currentTitle = playerMetadata()?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)

                        AppLog.d(TAG, "Syncing metadata from playback state bundle: $title, current: $currentTitle")
                        
                        if (currentTitle != title) {
                            val metadata = MediaMetadataCompat.Builder()
                                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist ?: "")
                                .build()
                            setSessionMetadata(metadata)
                            update = true
                        }
                    } else if (playbackStateCompat.state == PlaybackStateCompat.STATE_NONE ||
                        playbackStateCompat.state == PlaybackStateCompat.STATE_STOPPED) {
                        AppLog.d(TAG, "Playback state is NONE/STOPPED, restoring weather")
                        showingWeather = true
                        isUserPaused = false
                        checkAndUpdateWeatherMetadata()
                    }
                }
            }
            if (action == MEDIA_METADATA_COMPAT) {
                val mediaMetadataCompat =
                    extras.getParcelable<MediaMetadataCompat?>(MEDIA_METADATA_COMPAT)
                if (mediaMetadataCompat != null) {
                    val title = mediaMetadataCompat.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                    AppLog.d(TAG, "onCustomAction MEDIA_METADATA_COMPAT: title='$title'")
                    if (title.isNullOrBlank()) {
                        showingWeather = true
                        isUserPaused = false
                        checkAndUpdateWeatherMetadata()
                    } else {
                        showingWeather = false
                        setSessionMetadata(mediaMetadataCompat)
                        // Niente requestAudioFocus(): il focus audio lo prende già la WebView quando suona
                        // e toglierglielo la mette subito in pausa (stesso fix di "fix spotify auto pause")
                        update = true
                    }
                }
            }
            // Senza più niente da mostrare updateNotification toglie la notifica: cancel() da solo non toglie
            // quella del servizio in primo piano
            if (cancel || update) updateNotification()
        }
        result.sendResult(null)
    }

    // A chi va il tocco sulla scheda del player. Con una car app nel pacchetto questo servizio non è un'app media nel menu
    // di Android Auto: il tocco va al componente che la sessione scrive in questo extra, se è nel menu, altrimenti alla
    // prima app del pacchetto nel menu, cioè la Wide, che prende il posto del navigatore aperto. Con l'opzione "Il tocco
    // sul player apre CarWeb" si scrive la Main, tranne quando suona la Wide. Android Auto si collega a quel componente anche
    // come MediaBrowser: risponde CarService. Visto nel codice di Android Auto 18.1: una versione che non legge l'extra apre
    // la Wide, come senza opzione
    private var playerCardTarget: String? = null

    private fun applyPlayerCardTarget() {
        val target = CarService::class.java.name.takeIf {
            settingsPreferences.getBoolean(PLAYER_CARD_OPENS_MAIN, false) &&
                    MediaFocusManager.getActiveSource() != MediaFocusManager.Source.WIDE_APP
        }
        if (target == playerCardTarget) return
        playerCardTarget = target
        mMediasessioncompat?.setExtras(Bundle().apply { target?.let { putString(EXTRA_BROWSE_SERVICE, it) } })
        Log.d(TAG, "Player card tap goes to: ${target ?: "the first app of the package in the menu"}")
    }

    // Ogni stato pubblicato dichiara anche la ricerca vocale: senza, l'Assistente (e Gemini) non manda
    // "metti … su AABrowser" all'app
    internal fun publishPlaybackState(state: PlaybackStateCompat) {
        applyPlayerCardTarget()
        appOnPlayer?.let {
            it.stateUnder = state
            if (!(it.yieldsToPage && isPlayingState(state.state))) return
            hideApp()
            return
        }
        val withVoiceSearch = PlaybackStateCompat.Builder(state)
            .setActions(state.actions or VOICE_SEARCH_ACTIONS)
            .build()
        mMediasessioncompat?.setPlaybackState(withVoiceSearch)
        logPlayerState(withVoiceSearch.state)
    }

    // Microfono dei comandi vocali in ascolto (anche col doppio tocco su ⏮ e l'app dietro): in auto il player mostra
    // "🎤 In ascolto…" e sotto quello che si sta capendo. I metadati che arrivano intanto (pagine, meteo) si tengono da
    // parte e tornano alla fine
    internal var voiceListening = false
    // Un'app del telefono che ha il player (CarMediaAppPlayer)
    internal var appOnPlayer: AppOnPlayer? = null
    // Android Auto ha chiesto il player a collegamento con l'auto già noto (dopo un'installazione chiede prima, quando il telefono
    // non è ancora in auto, e poi non più: la scheda dell'app non compariva, registro del 20/12)
    internal var androidAutoAskedInCar = false
    internal var metadataUnderVoice: MediaMetadataCompat? = null

    /** I metadati di quello che suona: mentre si ascolta un comando vocale quelli tenuti da parte. */
    private fun playerMetadata(): MediaMetadataCompat? =
        appOnPlayer?.let { it.metadataUnder } ?: if (voiceListening) metadataUnderVoice else mMediacontrollercompat?.metadata

    // In auto, ogni cambio di stato del player: dice se la scheda di Android Auto aveva qualcosa da mostrare
    private var loggedPlayerState = -1

    private fun logPlayerState(state: Int) {
        if (state == loggedPlayerState || !isInCar()) return
        loggedPlayerState = state
        val titled = playerMetadata()?.getString(MediaMetadataCompat.METADATA_KEY_TITLE).isNullOrEmpty().not()
        com.fcaronte.aabrowser.utils.DiagnosticLog.i(
            TAG,
            "player: state=$state title=$titled active=${mMediasessioncompat?.isActive} weather=${isWeatherEnabled()}"
        )
    }

    /** Metadati del player, tranne mentre si ascolta un comando vocale: allora restano da parte fino alla fine. */
    internal fun setSessionMetadata(metadata: MediaMetadataCompat) {
        applyPlayerCardTarget()
        appOnPlayer?.let {
            it.metadataUnder = metadata
            return
        }
        if (voiceListening) metadataUnderVoice = metadata else mMediasessioncompat?.setMetadata(metadata)
    }

    private fun broadcastPlaybackAction(action: Long) {
        val bundle = Bundle().apply { putLong(PLAYBACK_ACTION, action) }
        if (mMediasessioncompat?.isActive == true) {
            mMediasessioncompat!!.sendSessionEvent(PLAYBACK_ACTION, bundle)
        }
    }

    private class MediaSessionCallback(private val service: CarMediaService) :
        MediaSessionCompat.Callback() {
        override fun onPlay() {
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            service.appOnPlayer?.let {
                it.onPlayPause(true)
                return
            }
            val currentTitle = service.mMediacontrollercompat?.metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE) ?: ""
            // Scheda del meteo, anche mentre carica o mentre il player mostra "In ascolto…": ▶ aggiorna il meteo.
            // Fuori dall'auto il meteo non c'è: ▶ (es. cuffie) va alla pagina
            val weatherCard = service.isWeatherEnabled() && service.isInCar() &&
                    (service.showingWeather || currentTitle.contains("°C") ||
                            currentTitle == service.getString(R.string.weather_updating))
            if (weatherCard) {
                AppLog.d(TAG, "Play pressed in weather mode -> showing updating message and refreshing weather")
                
                service.showingWeather = true
                service.isUserPaused = false

                val updatingTitle = service.getString(R.string.weather_updating)
                val previous = service.playerMetadata()
                val artistStr = previous?.getString(MediaMetadataCompat.METADATA_KEY_ARTIST) ?: service.getString(R.string.weather_generic)
                val existingBitmap = previous?.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)

                val updatingMetadata = MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, updatingTitle)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artistStr)
                    .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, updatingTitle)
                    .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, artistStr)
                    .apply {
                        if (existingBitmap != null) {
                            putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, existingBitmap)
                            putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, existingBitmap)
                        }
                    }
                    .build()
                service.setSessionMetadata(updatingMetadata)
                service.updateNotification()

                // Nel lavoro del meteo: scollegando l'auto si annulla anche questo
                service.weatherCheckJob?.cancel()
                service.weatherCheckJob = service.serviceScope.launch {
                    val weather = fetchWeather(service.applicationContext)
                    if (weather != null && service.mMediasessioncompat != null && service.isInCar()) {
                        service.showingWeather = true
                        val titleStr = "${weather.temperature.toInt()}°C • ${weather.description}"
                        val newArtistStr = weather.locationName

                        val metadata = MediaMetadataCompat.Builder()
                            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, titleStr)
                            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, newArtistStr)
                            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, titleStr)
                            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, newArtistStr)
                            .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, weather.bitmap)
                            .putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, weather.bitmap)
                            .build()
                        service.setSessionMetadata(metadata)

                        service.publishPlaybackState(service.weatherPlaybackState())
                        service.updateNotification()
                        AppLog.d(TAG, "Weather refreshed successfully via Play button: $titleStr")
                    }
                }
                return
            }

            service.showingWeather = false
            service.isUserPaused = false
            // Il focus audio lo chiede la WebView quando riparte (vedi onCustomAction)
            service.broadcastPlaybackAction(PlaybackStateCompat.ACTION_PLAY)
        }

        override fun onPause() {
            service.appOnPlayer?.let {
                it.onPlayPause(false)
                return
            }
            service.showingWeather = false
            service.isUserPaused = true
            service.abandonAudioFocus()
            service.broadcastPlaybackAction(PlaybackStateCompat.ACTION_PAUSE)
        }

        override fun onStop() {
            service.appOnPlayer?.let {
                it.onPlayPause(false)
                return
            }
            service.showingWeather = true
            service.isUserPaused = false
            service.abandonAudioFocus()
            service.broadcastPlaybackAction(PlaybackStateCompat.ACTION_STOP)
        }

        override fun onSkipToPrevious() {
            if (service.appOnPlayer != null) return
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            AppLog.d(TAG, "Transport: skip to previous")
            service.broadcastPlaybackAction(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)
        }

        override fun onSkipToNext() {
            if (service.appOnPlayer != null) return
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            AppLog.d(TAG, "Transport: skip to next")
            service.broadcastPlaybackAction(PlaybackStateCompat.ACTION_SKIP_TO_NEXT)
        }

        // Doppio tocco su ⏮ (anche al volante) = microfono dei comandi vocali. Il primo tocco aspetta il secondo per
        // DOUBLE_TAP_MS: prima andava subito al precedente (indietro di 10 s o il video prima) anche col doppio tocco
        private val previousHandler = Handler(Looper.getMainLooper())
        private var previousPending = false
        private val delayedPrevious = Runnable {
            previousPending = false
            if (seeksInsteadOfSkipping(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)) seekByKey(-KEY_SEEK_MS) else onSkipToPrevious()
        }

        // Un video senza brani (es. un video singolo di YouTube) dichiara solo il salto nel tempo: Android scarta ⏭ se
        // lo stato non lo prevede, e con ⏮ la pagina cercherebbe per 1,5 s un pulsante che non c'è. I tasti fanno ±10 s
        // subito, come quelli che Android Auto mostra sullo schermo per questi video
        private fun seeksInsteadOfSkipping(skip: Long): Boolean {
            val actions = service.mMediacontrollercompat?.playbackState?.actions ?: return false
            return (actions and skip) == 0L && (actions and PlaybackStateCompat.ACTION_SEEK_TO) != 0L
        }

        // La posizione arriva dalla pagina con circa un secondo di ritardo: i tocchi ravvicinati si sommano all'ultimo salto
        private var keySeekTarget = 0L
        private var keySeekAt = 0L

        private fun seekByKey(deltaMs: Long) {
            val state = service.mMediacontrollercompat?.playbackState ?: return
            if (state.position < 0) return
            val now = SystemClock.elapsedRealtime()
            val from = when {
                now - keySeekAt < KEY_SEEK_SUM_MS -> keySeekTarget
                state.state == PlaybackStateCompat.STATE_PLAYING ->
                    state.position + ((now - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
                else -> state.position
            }
            keySeekTarget = (from + deltaMs).coerceAtLeast(0)
            keySeekAt = now
            onSeekTo(keySeekTarget)
        }

        // Tasti multimediali (anche quelli al volante), col log di cosa manda l'auto
        override fun onMediaButtonEvent(mediaButtonEvent: Intent?): Boolean {
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            val event = mediaButtonEvent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) }
            if (event != null) {
                AppLog.d(
                    TAG,
                    "Media button: ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action} " +
                            "repeat=${event.repeatCount} held=${event.eventTime - event.downTime} ms long=${event.isLongPress}"
                )
                if (event.keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onPreviousKey()
                    return true
                }
                if (event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT && seeksInsteadOfSkipping(PlaybackStateCompat.ACTION_SKIP_TO_NEXT)) {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) seekByKey(KEY_SEEK_MS)
                    return true
                }
            }
            return super.onMediaButtonEvent(mediaButtonEvent)
        }

        // Il microfono va alla schermata aperta (Wide o Main) come per l'Assistente, anche se non suona niente o il
        // player è di un'altra: prima arrivava solo a chi aveva il player, e la Main non lo gestiva
        private fun onPreviousKey() {
            if (!previousPending) {
                previousPending = true
                previousHandler.postDelayed(delayedPrevious, DOUBLE_TAP_MS)
                return
            }
            previousPending = false
            previousHandler.removeCallbacks(delayedPrevious)
            AppLog.d(TAG, "Media button: double tap on previous -> voice command")
            if (!VoiceCommandRouter.startListening()) service.showVoiceCommandNeedsApp()
        }

        override fun onFastForward() {
            AppLog.d(TAG, "Transport: fast forward")
        }

        override fun onRewind() {
            AppLog.d(TAG, "Transport: rewind")
        }

        // "Ok Google, metti … su AABrowser" (Assistente o Gemini): va alla Wide o alla Main aperta, che cerca
        // su YouTube e fa partire il primo risultato. Richiesta vuota ("metti la musica su AABrowser") = riprendi
        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            AppLog.d(TAG, "onPlayFromSearch (empty=${query.isNullOrBlank()})")
            AppLog.d(
                VoiceCommandRouter.DEBUG_TAG,
                "onPlayFromSearch from=${service.mMediasessioncompat?.currentControllerInfo?.packageName} " +
                        "query=\"$query\" extras={${describeExtras(extras)}}"
            )
            if (!VoiceCommandRouter.fromAssistant(query)) service.showVoiceCommandNeedsApp()
        }

        // Solo per la diagnosi: le azioni PREPARE non sono dichiarate, quindi non dovrebbe arrivare niente
        override fun onPrepareFromSearch(query: String?, extras: Bundle?) {
            AppLog.d(
                VoiceCommandRouter.DEBUG_TAG,
                "onPrepareFromSearch from=${service.mMediasessioncompat?.currentControllerInfo?.packageName} " +
                        "query=\"$query\" extras={${describeExtras(extras)}}"
            )
        }

        // "chiave: valore" e non "chiave=valore": AppLog nasconderebbe gli extra con title= e artist=
        @Suppress("DEPRECATION")
        private fun describeExtras(extras: Bundle?): String =
            extras?.keySet()?.joinToString { key -> "$key: ${extras.get(key)}" }.orEmpty()

        // Tasto 🎤 del player col meteo: il microfono della schermata aperta, come il doppio tocco su ⏮ ma anche
        // quando in AABrowser non ha ancora suonato niente
        override fun onCustomAction(action: String?, extras: Bundle?) {
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            if (action != VOICE_CUSTOM_ACTION) return
            AppLog.d(TAG, "Player button: voice command")
            if (!VoiceCommandRouter.startListening()) service.showVoiceCommandNeedsApp()
        }

        override fun onSeekTo(pos: Long) {
            if (service.appOnPlayer != null) return
            com.fcaronte.aabrowser.utils.BackgroundRest.wake("the player")
            val bundle = Bundle().apply {
                putLong(PLAYBACK_ACTION, PlaybackStateCompat.ACTION_SEEK_TO)
                putLong("SeekPosition", pos)
            }
            service.mMediasessioncompat?.sendSessionEvent(PLAYBACK_ACTION, bundle)
        }
    }

    fun stateChanged(playbackStateCompat: PlaybackStateCompat): Boolean {
        if (mMediacontrollercompat?.playbackState == null) return false
        return mMediacontrollercompat!!.playbackState.state != playbackStateCompat.state
    }

    companion object {
        const val TAG = "CarMediaService"
        private const val ASKED_WAIT_MS = 25_000L
        private const val ASKED_RESTART_GAP_MS = 10 * 60_000L
        private const val PLAYBACK_STATE_COMPAT = "PlaybackStateCompat"
        private const val MEDIA_METADATA_COMPAT = "MediaMetadataCompat"
        private const val PLAYBACK_ACTION = "PlaybackAction"
        private const val PLAYER_CARD_OPENS_MAIN = "player_card_opens_main"
        private const val EXTRA_BROWSE_SERVICE = "android.media.session.BROWSE_SERVICE"
        // Stesso id di CarMediaNotificationManager
        const val NOTIFICATION_ID = 600
        private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"
        private const val VOICE_SEARCH_ACTIONS = PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH
        const val VOICE_CUSTOM_ACTION = "com.fcaronte.aabrowser.VOICE_COMMAND"
        // Due tocchi su ⏮ entro questo tempo = comando vocale (il primo da solo va al precedente dopo l'attesa)
        private const val DOUBLE_TAP_MS = 400L
        private const val KEY_SEEK_MS = 10_000L
        private const val KEY_SEEK_SUM_MS = 2_000L
        const val WEATHER_ACTIONS = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE

        private var runningService: WeakReference<CarMediaService>? = null

        /** Microfono dei comandi vocali (Main e Wide): in ascolto, con [text] capito finora, oppure finito. */
        fun showVoiceListening(listening: Boolean, text: String? = null) {
            runningService?.get()?.applyVoiceListening(listening, text)
        }

        /** Una pagina sta suonando sul player di Android Auto (non il meteo, non in pausa): serve a riprenderla dopo un'app (VirtualAppAudio). */
        fun isBrowserPlaying(): Boolean {
            val service = runningService?.get() ?: return false
            if (service.appOnPlayer != null) return false
            val state = service.mMediacontrollercompat?.playbackState?.state ?: return false
            return service.isPlayingState(state)
        }

        /** L'app del telefono che suona senza un player suo: nome, icona e tasti sul player di Android Auto. */
        fun showPhoneApp(packageName: String, yieldsToPage: Boolean, onPlayPause: (Boolean) -> Unit) {
            runningService?.get()?.showApp(packageName, yieldsToPage, onPlayPause)
        }

        fun phoneAppShown(): Boolean = runningService?.get()?.appOnPlayer != null

        fun showPhoneAppState(playing: Boolean) {
            runningService?.get()?.showAppState(playing)
        }

        fun hidePhoneApp() {
            runningService?.get()?.hideApp()
        }

        /** La musica di CarWeb non si ferma quando Android Auto si collega a CarWeb stessa ([keepPlayingThrough]). */
        fun keepPlayingThroughHeadUnit(): Job? = runningService?.get()?.keepPlayingThrough()

        /** Comandi vocali "pausa", "riprendi", "prossimo", "precedente": come i tasti del player di Android Auto. */
        fun sendPlayerCommand(action: VoiceCommands.PlayerAction) {
            val controls = runningService?.get()?.mMediacontrollercompat?.transportControls ?: return
            when (action) {
                VoiceCommands.PlayerAction.PLAY -> controls.play()
                VoiceCommands.PlayerAction.PAUSE -> controls.pause()
                VoiceCommands.PlayerAction.NEXT -> controls.skipToNext()
                VoiceCommands.PlayerAction.PREVIOUS -> controls.skipToPrevious()
            }
        }

        /** Prove (build di debug): la stessa chiamata che fa l'Assistente per "metti [query] su AABrowser". */
        fun simulateVoiceSearch(query: String): Boolean {
            val controls = runningService?.get()?.mMediacontrollercompat?.transportControls ?: return false
            controls.playFromSearch(query, Bundle())
            return true
        }

        fun startServiceIfEnabled(context: Context) {
            val prefs = context.getSharedPreferences("aa_browser_settings", Context.MODE_PRIVATE)
            val mediaPlayerEnabled = prefs.getBoolean("media_player_enabled", true)
            if (mediaPlayerEnabled) {
                try {
                    val intent = Intent(context, CarMediaService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                    AppLog.d(TAG, "CarMediaService requested to start.")
                } catch (e: Exception) {
                    AppLog.e(TAG, "Failed to start CarMediaService: ${e.message}")
                }
            }
        }
    }
}
