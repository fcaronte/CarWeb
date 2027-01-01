package com.fcaronte.aabrowser.mediaservice

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.util.Log
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.voice.WideSync
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.web.UrlUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Collega UNA WebView (una scheda della Main oppure la Wide) al player di Android Auto.
 * Ogni WebView ha la sua istanza e MediaFocusManager decide quale istanza controlla il player:
 * solo quella pubblica metadati/stato e riceve i comandi (play, pausa, avanti, ...).
 *
 * I metodi pubblici si possono chiamare da qualunque thread (anche dal thread del ponte JavaScript):
 * lo stato viene sempre aggiornato sul main thread, nell'ordine in cui arrivano le chiamate.
 */
class MediaSessionManager(
    private val context: Context,
    override val source: MediaFocusManager.Source = MediaFocusManager.Source.MAIN_APP
) : MediaFocusManager.MediaClient {

    init {
        com.fcaronte.aabrowser.utils.BackgroundReport.pages.add(this)
    }

    override fun pauseMedia() {
        // Già in pausa: niente script, su alcuni siti il tasto play/pausa è un interruttore e la farebbe ripartire
        if (!isPlayingState(lastState)) return
        AppLog.d(TAG, "pauseMedia triggered by MediaFocusManager for source $source")
        remote?.let { it.pause(); return }
        onPause?.invoke()
    }

    override fun onFocusLost() {
        AppLog.d(TAG, "Focus lost for source $source")
        // Un PLAYING in attesa non deve più arrivare al player: ora appartiene a un altro client
        cancelPendingPlaying()
    }

    override fun onFocusGained() {
        AppLog.d(TAG, "Focus gained for source $source")
        syncWithMediaService()
    }

    private var mediaBrowser: MediaBrowserCompat? = null
    private var mediaController: MediaControllerCompat? = null
    var onPlay: (() -> Unit)? = null
    var onPause: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null
    var onSkipToNext: (() -> Unit)? = null
    var onSkipToPrevious: (() -> Unit)? = null
    var onSeekTo: ((Long) -> Unit)? = null
    var onHeartTapped: (() -> Unit)? = null

    /** Un player nativo (ExoPlayer) che suona al posto della pagina: comandi e stato del player di Android Auto passano da lui. */
    interface Remote {
        fun play()
        fun pause()
        fun skip(by: Int)
        fun seekTo(positionMs: Long)
    }

    @Volatile
    private var remote: Remote? = null
    private var viaRemote = false

    /** Dal thread principale. Mentre il player nativo c'è, gli stati e i metadati della pagina (ferma) non contano. */
    fun attachRemote(r: Remote, title: String?, canSeek: Boolean, canSkip: Boolean, durationMs: Long = 0, artist: String? = null, artUrl: String? = null) {
        remote = r
        viaRemote = true
        try {
            setPlaybackCapabilities(canSeek, canSkip, canSkip)
            if (title != null) {
                updateMetadata(title, artist, artUrl, durationMs)
            } else {
                val shown = lastTitle.takeIf { it.isNotBlank() } ?: fallbackTitle()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.app_name)
                updateMetadata(shown, artist ?: lastArtist, artUrl ?: lastArtUrl, lastDuration)
            }
        } finally {
            viaRemote = false
        }
    }

    fun remoteState(r: Remote, state: Int, positionMs: Long, speed: Float, start: Boolean) {
        if (remote !== r) return
        viaRemote = true
        try {
            updatePlaybackState(state, positionMs, speed, isPlaybackStart = start)
        } finally {
            viaRemote = false
        }
    }

    fun detachRemote(r: Remote, positionMs: Long) {
        if (remote !== r) return
        viaRemote = true
        try {
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED, positionMs, 1.0f, pauseIfUnwanted = false)
        } finally {
            viaRemote = false
            remote = null
        }
    }

    // false quando la pagina non è visibile (scheda in background): una riproduzione partita da sola
    // non può prendersi il player e viene messa in pausa
    var canTakeFocus: () -> Boolean = { true }

    // Pagina della Main aperta o tornata davanti mentre suona un altro schermo (la Wide, o per il telefono la Main in auto):
    // non parte da sola e non gli toglie l'audio finché l'utente non la tocca (o lo chiede a voce)
    @Volatile
    private var held = false

    /** La Main si apre o torna davanti: se un altro schermo sta suonando, questa pagina aspetta l'utente. */
    fun holdIfOtherScreenPlays() {
        if (source != MediaFocusManager.Source.MAIN_APP || !otherScreenPlays()) return
        if (!held) com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "another screen is playing: this page waits for the user")
        held = true
    }

    // La Wide per ogni pagina della Main; la pagina in auto (anche nella finestra nascosta) solo per quella del telefono
    private fun otherScreenPlays(): Boolean = wideIsPlaying() || (!isCarPage && carPageIsPlaying())

    /** L'utente ha toccato la pagina, o ha chiesto lui di farla partire. */
    fun userTookOver() {
        held = false
    }

    /** Vero finché la pagina aspetta l'utente e l'altro schermo suona ancora. */
    fun waitsForUser(): Boolean = held && otherScreenPlays()

    // La scheda di questa WebView (Main): la stessa scheda può avere due pagine, sul telefono e sull'auto
    override var tabKey: String? = null

    // Questa pagina è quella della Main sull'auto (la Main del telefono ha un'altra pagina della stessa scheda, che non decide niente)
    var isCarPage = false

    // La Main nascosta della ripresa senza Shizuku (ResumeHost): quando parte la pagina della Main vera, questa si chiude
    var isHiddenHost = false

    // L'indirizzo della pagina (Wide): per la scheda della Main che le fa da specchio. Dal thread principale
    var pageUrl: () -> String? = { null }

    // La Main ha appena preso il player dalla Wide: dov'era la Wide in quel momento
    var onTakingOverWide: ((Snapshot) -> Unit)? = null

    private var lastPositionAt = 0L

    /** La pagina e il punto della Wide. */
    class Snapshot(val url: String, val positionMs: Long)

    // Titolo provvisorio (es. titolo della pagina) da mostrare finché la pagina non invia i metadati
    var fallbackTitle: () -> String? = { null }

    // Un video singolo mostra lo skip invece di -10/+10 s (la scelta nelle Impostazioni, solo su YouTube)
    var singleVideoAsTracks: () -> Boolean = { false }

    private var canSeek = true
    private var canSkipNext = false
    private var canSkipPrevious = false

    private var lastState: Int = PlaybackStateCompat.STATE_NONE
    private var lastPosition: Long = -1
    private var lastSpeed: Float = 1.0f
    private var isLiveStream: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val metadataScope = CoroutineScope(Dispatchers.Main)
    private var pendingPlayingJob: Job? = null
    private var lastUnwantedPauseTime = 0L
    private var lastTitle: String = ""
    private var lastArtist: String? = null
    private var lastArtUrl: String? = null
    private var lastBitmap: Bitmap? = null
    private var lastDuration: Long = 0

    private val connectionCallback = object : MediaBrowserCompat.ConnectionCallback() {

        override fun onConnected() {
            mediaBrowser?.let {
                if (it.isConnected) {
                    try {
                        mediaController =
                            MediaControllerCompat(context, it.sessionToken).apply {
                                registerCallback(controllerCallback)
                            }

                        AppLog.d(
                            TAG,
                            "MediaBrowser connected & MediaController initialized for $source."
                        )

                        if (MediaFocusManager.isFocusOwner(this@MediaSessionManager)) {
                            syncWithMediaService()
                        }

                    } catch (e: Exception) {
                        AppLog.e(
                            TAG,
                            "Error initializing MediaController for $source",
                            e
                        )
                    }
                }
            }
        }

        override fun onConnectionSuspended() {
            AppLog.w(TAG, "MediaBrowser connection suspended for $source.")
            mediaController?.unregisterCallback(controllerCallback)
            mediaController = null
        }

        override fun onConnectionFailed() {
            AppLog.e(TAG, "MediaBrowser connection failed for $source.")
            mediaController = null
        }
    }

    private val controllerCallback = object : MediaControllerCompat.Callback() {

        override fun onSessionEvent(event: String?, extras: Bundle?) {

            if (event == "PlaybackAction") {

                if (!MediaFocusManager.isFocusOwner(this@MediaSessionManager)) {
                    AppLog.d(TAG, "Ignoring PlaybackAction for $source: focus owned by ${MediaFocusManager.getActiveSource()}")
                    return
                }

                val action = extras?.getLong("PlaybackAction") ?: 0L

                AppLog.d(
                    "AABrowserPlayback",
                    "Received PlaybackAction ($source): $action"
                )

                remote?.let { r ->
                    AppLog.i("AABrowserPlayback", "command $action -> native player")
                    val seek = extras?.getLong("SeekPosition") ?: 0L
                    metadataScope.launch(Dispatchers.Main) {
                        when (action) {
                            PlaybackStateCompat.ACTION_PLAY -> r.play()
                            PlaybackStateCompat.ACTION_PAUSE, PlaybackStateCompat.ACTION_STOP -> r.pause()
                            PlaybackStateCompat.ACTION_SKIP_TO_NEXT -> r.skip(1)
                            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS -> r.skip(-1)
                            PlaybackStateCompat.ACTION_SEEK_TO -> r.seekTo(seek)
                        }
                    }
                    return
                }

                when (action) {

                    PlaybackStateCompat.ACTION_PLAY -> {
                        metadataScope.launch(Dispatchers.Main) { onPlay?.invoke() }
                    }

                    PlaybackStateCompat.ACTION_PAUSE -> {
                        metadataScope.launch(Dispatchers.Main) { onPause?.invoke() }
                    }

                    PlaybackStateCompat.ACTION_STOP -> {
                        metadataScope.launch(Dispatchers.Main) { onStop?.invoke() }
                    }

                    PlaybackStateCompat.ACTION_SKIP_TO_NEXT -> {
                        metadataScope.launch(Dispatchers.Main) { onSkipToNext?.invoke() }
                    }

                    PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS -> {
                        metadataScope.launch(Dispatchers.Main) { onSkipToPrevious?.invoke() }
                    }

                    PlaybackStateCompat.ACTION_SEEK_TO -> {
                        val pos = extras?.getLong("SeekPosition") ?: 0L
                        metadataScope.launch(Dispatchers.Main) { onSeekTo?.invoke(pos) }
                    }
                }

            } else if (event == "CUSTOM_ACTION") {

                if (!MediaFocusManager.isFocusOwner(this@MediaSessionManager)) return

                val actionStr = extras?.getString("CUSTOM_ACTION")

                if (actionStr == "ACTION_SPOTIFY_HEART") {
                    metadataScope.launch(Dispatchers.Main) { onHeartTapped?.invoke() }
                }
            }
        }
    }

    fun connect() {
        if (mediaBrowser == null) {
            AppLog.d(TAG, "Connecting MediaBrowser for $source...")
            mediaBrowser = MediaBrowserCompat(
                context,
                ComponentName(
                    context,
                    CarMediaService::class.java
                ),
                connectionCallback,
                null
            ).apply {
                connect()
            }
        }
    }

    fun disconnect() {
        runOnMain {
            AppLog.d(TAG, "Disconnecting MediaBrowser for $source...")
            // Se il player era di questa WebView lo azzera prima di staccarsi; le copertine in arrivo non servono più
            releaseMediaFocus()
            metadataScope.coroutineContext.cancelChildren()
            mediaController?.unregisterCallback(controllerCallback)
            mediaBrowser?.disconnect()
            mediaBrowser = null
            mediaController = null
        }
    }

    /**
     * Il media di questa WebView non esiste più (pagina cambiata, ricaricata o chiusa):
     * se il player era suo viene azzerato e liberato.
     */
    fun releaseMediaFocus() {
        runOnMain {
            cancelPendingPlaying()
            val wasOwner = MediaFocusManager.isFocusOwner(this)
            resetMediaState()
            if (wasOwner) {
                AppLog.d(TAG, "Releasing media focus for $source and clearing the player")
                actualUpdatePlaybackState(PlaybackStateCompat.STATE_NONE, 0L, 1.0f)
                sendMetadata("", null, null, 0)
            }
            MediaFocusManager.releaseMediaFocus(this)
        }
    }

    fun setPlaybackCapabilities(
        canSeek: Boolean,
        canSkipNext: Boolean,
        canSkipPrevious: Boolean
    ) {
        if (remote != null && !viaRemote) return
        runOnMain {
            if (remote != null && !viaRemote) return@runOnMain
            AppLog.d(
                "AABrowserPlayback",
                "SET CAPABILITIES ($source): seek=$canSeek, next=$canSkipNext, previous=$canSkipPrevious"
            )

            val changed =
                this.canSeek != canSeek ||
                        this.canSkipNext != canSkipNext ||
                        this.canSkipPrevious != canSkipPrevious

            this.canSeek = canSeek
            this.canSkipNext = canSkipNext
            this.canSkipPrevious = canSkipPrevious

            if (changed && MediaFocusManager.isFocusOwner(this)) {
                publishPlaybackState()
            }
        }
    }

    /**
     * [isPlaybackStart] = true quando la chiamata arriva da un vero avvio della riproduzione
     * (evento "play" della pagina) e non da un aggiornamento periodico della posizione.
     */
    /** Questa WebView ha il player di Android Auto (per il registro e per chi decide se fidarsi di uno stato). */
    fun isOwner(): Boolean = MediaFocusManager.isFocusOwner(this)

    fun updatePlaybackState(
        state: Int,
        position: Long,
        speed: Float = 1.0f,
        isPlaybackStart: Boolean = false,
        // false per Spotify: lo stato di una pagina che non ha il player può essere solo lo specchio di un'altra scheda dello
        // stesso account, e metterla in pausa ferma la riproduzione vera
        pauseIfUnwanted: Boolean = true
    ) {
        if (remote != null && !viaRemote) return
        runOnMain {
            // Una chiamata partita dalla pagina prima del player nativo può arrivare dopo: non deve sovrascrivere il suo stato
            if (remote != null && !viaRemote) return@runOnMain
            AppLog.d(TAG, "updatePlaybackState ($source): state=$state, pos=$position, speed=$speed, start=$isPlaybackStart, isFocusOwner=${MediaFocusManager.isFocusOwner(this)}")

            // La finestra nascosta già chiusa può ancora segnalare «suono»: si riprendeva il player e la pagina vera, appena
            // partita, finiva in pausa (registro dell'11/12/2026)
            if (isHiddenHost && !ResumeHost.isRunning && isPlayingState(state)) return@runOnMain

            val wasPlaying = isPlayingState(lastState)
            val isPlaying = isPlayingState(state)

            lastState = state
            lastPosition = position
            lastSpeed = speed
            lastPositionAt = android.os.SystemClock.elapsedRealtime()

            if (isPlaying != wasPlaying) {
                val where = when {
                    source != MediaFocusManager.Source.MAIN_APP -> "Wide"
                    isHiddenHost -> "hidden window"
                    isCarPage -> "Main in the car"
                    else -> "phone"
                }
                com.fcaronte.aabrowser.utils.StartupClock.audio(isPlaying, where) {
                    com.fcaronte.aabrowser.smartphone.VirtualAppAudio.describe(context)
                }
            }

            if (isPlaying && isHiddenHost) ResumeHost.hiddenPlays()

            // Passaggio al volo: la pagina della Main vera suona, la finestra nascosta può chiudersi
            if (isPlaying && !isHiddenHost && ResumeHost.handOverPending) ResumeHost.realMainPlays()

            if (!MediaFocusManager.isFocusOwner(this)) {
                // Una pausa di chi non ha il player non cambia nulla
                if (!isPlaying) return@runOnMain

                // La stessa scheda ha anche la pagina dell'auto: quella è la pagina che conta. Questa (del telefono) non prende il player
                // e non viene messa in pausa: i due stati sono lo stesso (visto con Spotify: le due pagine si mettevano in pausa a vicenda)
                if (!isCarPage && tabKey != null && synchronized(carTabKeys) { tabKey in carTabKeys }) return@runOnMain

                // Spotify: la stessa scheda aperta in due posti (telefono e auto) con lo stesso account. Se l'altra pagina ha già il player
                // e suona, questo è solo lo specchio del suo stato: prendere il player la metterebbe in pausa, e la pausa vale per l'account
                if (!pauseIfUnwanted) {
                    val owner = MediaFocusManager.activeClient() as? MediaSessionManager
                    if (owner != null && owner !== this && tabKey != null && owner.tabKey == tabKey && isPlayingState(owner.lastState)) {
                        AppLog.d(TAG, "Spotify report of ${tabKey} ignored: the other page of the same tab owns the player and plays")
                        return@runOnMain
                    }
                }

                // Riproduzione appena avviata qui: il player passa a questa WebView e la precedente
                // viene messa in pausa (onFocusGained ha già inviato metadati e stato)
                val isNewPlayback = isPlaybackStart || !wasPlaying
                // Preso dalla Wide: va letto prima, dopo il passaggio il player non è più suo
                val wide = if (source == MediaFocusManager.Source.MAIN_APP) wideSnapshot() else null
                if (isNewPlayback && !waitsForUser() && !(isHiddenHost && wideIsPlaying()) && canTakeFocus() && MediaFocusManager.requestMediaFocus(this)) {
                    wide?.let { onTakingOverWide?.invoke(it) }
                    return@runOnMain
                }

                // Riproduzione che non può avere il player (scheda in background, aggiornamento
                // arrivato in ritardo da una pagina già sganciata): la fermiamo per non avere due audio
                if (pauseIfUnwanted) pauseUnwantedPlayback()
                return@runOnMain
            }

            publishPlaybackState()
        }
    }

    fun updateMetadata(
        title: String,
        artist: String?,
        artUrl: String?,
        duration: Long = 0
    ) {
        if (remote != null && !viaRemote) return
        runOnMain {
            if (remote != null && !viaRemote) return@runOnMain
            val mediaChanged = (title != lastTitle || artist != lastArtist)
            lastTitle = title
            lastArtist = artist
            lastDuration = duration

            val wasLive = isLiveStream
            isLiveStream = duration <= 0
            val isOwner = MediaFocusManager.isFocusOwner(this)

            if (mediaChanged) {
                AppLog.d(TAG, "Media changed ($source): title='$title', artist='$artist', duration=$duration")
            }

            AppLog.d(
                "AABrowserPlayback",
                "updateMetadata ($source): title='$title', artist='$artist', artUrl=$artUrl, duration=$duration, isFocusOwner=$isOwner"
            )

            if (title.isBlank()) {
                lastArtUrl = null
                lastBitmap = null
                if (isOwner) {
                    sendMetadata("", null, null, 0)
                }
                return@runOnMain
            }

            if (wasLive != isLiveStream && isOwner) {
                publishPlaybackState()
            }

            if (!artUrl.isNullOrBlank() && artUrl == lastArtUrl && lastBitmap != null) {
                if (isOwner) {
                    sendMetadataAndForceRefresh(title, artist, lastBitmap, duration)
                }
                return@runOnMain
            }

            if (isOwner) {
                sendMetadataAndForceRefresh(title, artist, null, duration)
            }

            if (!artUrl.isNullOrBlank() && artUrl != lastArtUrl) {
                lastArtUrl = artUrl
                lastBitmap = null
                metadataScope.launch {
                    try {
                        val bitmap = withContext(Dispatchers.IO) {
                            // Copertine del lettore locale: le legge l'app (player.local esiste solo nelle WebView)
                            if (LocalPlayer.isPlayerUrl(artUrl)) {
                                LocalPlayer.artworkBitmap(context, artUrl)
                            } else {
                                downloadArtwork(artUrl)
                            }
                        }
                        // La copertina vale solo se nel frattempo il brano non è cambiato
                        if (bitmap != null && artUrl == lastArtUrl) {
                            lastBitmap = bitmap
                            if (MediaFocusManager.isFocusOwner(this@MediaSessionManager)) {
                                sendMetadataAndForceRefresh(lastTitle, lastArtist, bitmap, lastDuration)
                            }
                        }
                    } catch (e: Exception) {
                        AppLog.e(TAG, "Error downloading artwork ($source): ${e.message}")
                    }
                }
            } else if (artUrl.isNullOrBlank()) {
                lastArtUrl = null
                lastBitmap = null
            }
        }
    }

    fun syncWithMediaService() {
        if (!MediaFocusManager.isFocusOwner(this)) return
        AppLog.d(TAG, "Syncing media service for $source with title='$lastTitle', state=$lastState")
        if (lastTitle.isNotBlank()) {
            sendMetadata(lastTitle, lastArtist, lastBitmap, lastDuration)
        } else {
            // La pagina non ha ancora inviato i metadati: il player non deve restare sul titolo
            // della riproduzione precedente
            val placeholder = fallbackTitle()?.takeIf { it.isNotBlank() } ?: context.getString(R.string.app_name)
            sendMetadata(placeholder, null, null, 0)
        }
        if (lastState != PlaybackStateCompat.STATE_NONE) {
            actualUpdatePlaybackState(lastState, lastPosition, lastSpeed)
        }
    }

    private fun publishPlaybackState() {
        if (lastState == PlaybackStateCompat.STATE_NONE) return

        if (lastState == PlaybackStateCompat.STATE_PLAYING) {
            // Breve attesa prima di mostrare PLAYING. Gli aggiornamenti che arrivano nel frattempo
            // vengono accorpati (partono i valori più recenti), così il PLAYING non viene rimandato
            // all'infinito e non può arrivare dopo una pausa successiva
            if (pendingPlayingJob?.isActive == true) return
            pendingPlayingJob = metadataScope.launch {
                delay(PLAYING_PUBLISH_DELAY_MS)
                pendingPlayingJob = null
                if (lastState == PlaybackStateCompat.STATE_PLAYING &&
                    MediaFocusManager.isFocusOwner(this@MediaSessionManager)
                ) {
                    actualUpdatePlaybackState(lastState, lastPosition, lastSpeed)
                }
            }
        } else {
            cancelPendingPlaying()
            actualUpdatePlaybackState(lastState, lastPosition, lastSpeed)
        }
    }

    private fun actualUpdatePlaybackState(
        state: Int,
        position: Long,
        speed: Float
    ) {
        val browser = mediaBrowser
        if (browser == null || !browser.isConnected) {
            AppLog.w(TAG, "actualUpdatePlaybackState ($source): MediaBrowser not connected yet.")
            return
        }

        AppLog.d(TAG, "actualUpdatePlaybackState ($source): sending state=$state, title='$lastTitle'")

        var actions =
            PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE

        val asTracks = canSeek && !isLiveStream && !canSkipNext && !canSkipPrevious && singleVideoAsTracks()
        if (canSkipNext || asTracks) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        if (canSkipPrevious || asTracks) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (!isLiveStream && canSeek && !asTracks) actions = actions or PlaybackStateCompat.ACTION_SEEK_TO

        val playbackState = PlaybackStateCompat.Builder()
            .setState(state, position, speed)
            .setActions(actions)
            .build()

        val bundle = Bundle().apply {
            putParcelable("PlaybackStateCompat", playbackState)
            putString("title", lastTitle)
            putString("artist", lastArtist)
        }

        browser.sendCustomAction("PlaybackStateCompat", bundle, null)
    }

    private fun sendMetadataAndForceRefresh(
        title: String,
        artist: String?,
        icon: Bitmap?,
        duration: Long
    ) {
        sendMetadata(title, artist, icon, duration)
        if (title.isNotBlank()) {
            // Ripubblica lo stato reale (mai forzato a PLAYING: una pagina in pausa resta in pausa)
            publishPlaybackState()
        }
    }

    private fun sendMetadata(
        title: String,
        artist: String?,
        icon: Bitmap?,
        duration: Long
    ) {
        val browser = mediaBrowser
        if (browser == null || !browser.isConnected) {
            AppLog.w(TAG, "sendMetadata ($source): MediaBrowser not connected yet.")
            return
        }

        AppLog.d(TAG, "sendMetadata to CarMediaService ($source): title='$title', artist='$artist'")

        val metadataBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist ?: "")

        if (duration > 0) {
            metadataBuilder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
        }

        icon?.let {
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
            metadataBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
        }

        val bundle = Bundle().apply {
            putParcelable("MediaMetadataCompat", metadataBuilder.build())
            putString("title", title)
            putString("artist", artist)
        }

        browser.sendCustomAction("MediaMetadataCompat", bundle, null)
    }

    private fun pauseUnwantedPlayback() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastUnwantedPauseTime < UNWANTED_PAUSE_INTERVAL_MS) return
        lastUnwantedPauseTime = now
        // Anche in rilascio: una pagina messa in pausa di continuo sembra bloccata
        Log.d(TAG, "Pausing playback of $source: the Android Auto player belongs to ${MediaFocusManager.getActiveSource()}")
        onPause?.invoke()
    }

    private fun cancelPendingPlaying() {
        pendingPlayingJob?.cancel()
        pendingPlayingJob = null
    }

    private fun resetMediaState() {
        lastTitle = ""
        lastArtist = null
        lastArtUrl = null
        lastBitmap = null
        lastDuration = 0
        lastState = PlaybackStateCompat.STATE_NONE
        lastPosition = -1
        lastSpeed = 1.0f
        isLiveStream = false
        // Pagina nuova: i tasti tornano quelli predefiniti finché la pagina non dice di avere brani
        canSeek = true
        canSkipNext = false
        canSkipPrevious = false
    }

    /** La pagina sta suonando (o sta caricando per farlo). */
    val isPlaying: Boolean get() = isPlayingState(lastState)

    private fun isPlayingState(state: Int): Boolean =
        state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_BUFFERING

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    /**
     * Copertina indicata dalla pagina: solo http(s), con tempi e dimensione limitati, ridotta come quelle di AAB
     * Media. Prima qualunque indirizzo e nessun limite: una copertina enorme o lenta teneva occupato il download.
     */
    private fun downloadArtwork(artUrl: String): Bitmap? {
        if (!UrlUtils.isWebUrl(artUrl)) return null
        val connection = URL(artUrl).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = ARTWORK_TIMEOUT_MS
            connection.readTimeout = ARTWORK_TIMEOUT_MS
            if (connection.contentLengthLong > MAX_ARTWORK_BYTES) return null
            val bytes = connection.inputStream.use { input ->
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    buffer.write(chunk, 0, read)
                    if (buffer.size() > MAX_ARTWORK_BYTES) return null
                }
                buffer.toByteArray()
            }
            LocalPlayer.decodeCover(bytes)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        /** Le schede che hanno la loro pagina sull'auto adesso (la Main in auto, anche in modalità diretta). */
        internal val carTabKeys = HashSet<String>()

        // Il punto della Wide che una schermata in background (telefono, finestra nascosta) sta riprendendo al posto suo
        private var wideResumeInBackground: String? = null

        /**
         * In questo collegamento una schermata in background sta suonando il punto della Wide: quello che salva resta della
         * Wide (anche dopo che la Wide se l'è preso).
         */
        @Volatile
        var backgroundPlaysForWide = false
            private set

        fun resumingForWide(url: String?) {
            wideResumeInBackground = url
            backgroundPlaysForWide = url != null
        }

        /**
         * La Wide si apre e la sua ripresa la sta facendo una schermata in background: l'indirizzo da cui continuare lei.
         * Null se non è così, se l'utente ha messo in pausa o se l'audio è ormai della Main sull'auto. Dal thread principale.
         */
        fun takeResumeForWide(): String? {
            val saved = wideResumeInBackground ?: return null
            wideResumeInBackground = null
            // Ancora in caricamento: parte dal punto salvato
            val owner = MediaFocusManager.activeClient() as? MediaSessionManager ?: return saved
            if (owner.source != MediaFocusManager.Source.MAIN_APP) return null
            if (owner.isCarPage && !owner.isHiddenHost) return null
            if (!owner.isPlayingState(owner.lastState)) return null
            val url = owner.pageUrl()?.takeIf { WideSync.canMirror(it) } ?: return saved
            val since = ((android.os.SystemClock.elapsedRealtime() - owner.lastPositionAt) * owner.lastSpeed).toLong()
            return WideSync.urlAt(url, (owner.lastPosition + since.coerceAtLeast(0L)) / 1000)
        }

        /** La Wide ha il player e sta suonando. */
        fun wideIsPlaying(): Boolean {
            val owner = MediaFocusManager.activeClient() as? MediaSessionManager ?: return false
            return owner.source == MediaFocusManager.Source.WIDE_APP && owner.isPlayingState(owner.lastState)
        }

        /** La Main in auto ha il player e sta suonando. */
        fun carPageIsPlaying(): Boolean {
            val owner = MediaFocusManager.activeClient() as? MediaSessionManager ?: return false
            return owner.source == MediaFocusManager.Source.MAIN_APP && owner.isCarPage && owner.isPlayingState(owner.lastState)
        }

        /** Dov'è la Wide, se il player è suo (anche in pausa); dal thread principale. */
        fun wideSnapshot(): Snapshot? {
            val owner = MediaFocusManager.activeClient() as? MediaSessionManager ?: return null
            if (owner.source != MediaFocusManager.Source.WIDE_APP) return null
            val url = owner.pageUrl() ?: return null
            // L'ultima posizione ha qualche secondo: se suona, si aggiunge il tempo passato
            val since = if (owner.isPlayingState(owner.lastState)) {
                ((android.os.SystemClock.elapsedRealtime() - owner.lastPositionAt) * owner.lastSpeed).toLong()
            } else 0L
            return Snapshot(url, owner.lastPosition + since.coerceAtLeast(0L))
        }

        fun setCarTab(tabKey: String, present: Boolean) {
            synchronized(carTabKeys) { if (present) carTabKeys.add(tabKey) else carTabKeys.remove(tabKey) }
        }

        private const val TAG = "MediaSessionManager"
        private const val PLAYING_PUBLISH_DELAY_MS = 500L
        private const val UNWANTED_PAUSE_INTERVAL_MS = 1000L
        private const val ARTWORK_TIMEOUT_MS = 10_000
        private const val MAX_ARTWORK_BYTES = 5L * 1024 * 1024
    }
}
