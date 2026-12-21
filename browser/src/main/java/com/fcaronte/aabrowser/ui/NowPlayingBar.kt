// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fcaronte.aabrowser.phone.MessageListener
import com.fcaronte.aabrowser.phone.PhoneApi
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Cosa suona sul telefono (Spotify, YouTube Music…), letto dalle sessioni multimediali di Android: serve l'accesso alle
 * notifiche, che CarWeb chiede già per i messaggi. In modalità diretta non c'è il cockpit di Android Auto con il suo
 * riquadro del brano, e la barra fa le sue veci nella home. Il brano e la copertina restano nel telefono: non si salva né si
 * scrive niente, e nel registro non finiscono i titoli.
 */
internal object NowPlaying {
    class Info(val title: String, val artist: String, val art: Bitmap?, val playing: Boolean, val app: String = "", val pkg: String = "")

    val info = mutableStateOf<Info?>(null)

    private val main = Handler(Looper.getMainLooper())
    private var manager: MediaSessionManager? = null
    private var component: ComponentName? = null
    private var controllers: List<MediaController> = emptyList()
    private var chosen: MediaController? = null
    private var started = false
    private var ownPackage = ""

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() { main.post { reload() } }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        main.post { track(list.orEmpty()) }
    }

    // Chi ascolta: la barra della home e, in modalità diretta, la sessione che manda il brano all'auto
    private var users = 0

    /** Chi vuole sapere quando cambia il brano senza stare in una composizione (la sessione diretta). Dal thread principale. */
    val listeners = java.util.concurrent.CopyOnWriteArrayList<(Info?) -> Unit>()

    fun start(context: Context) {
        users++
        if (started) return
        if (!PhoneApi.hasAccess(context)) {
            DiagnosticLog.i("NowPlaying", "no notification access: the music bar stays hidden")
            return
        }
        val app = context.applicationContext
        ownPackage = app.packageName
        appContext = app
        val m = app.getSystemService(MediaSessionManager::class.java) ?: return
        val c = ComponentName(app, MessageListener::class.java)
        try {
            m.addOnActiveSessionsChangedListener(sessionsListener, c, main)
            manager = m
            component = c
            started = true
            track(m.getActiveSessions(c))
        } catch (error: SecurityException) {
            DiagnosticLog.w("NowPlaying", "media sessions refused: ${error.javaClass.simpleName}")
        }
    }

    fun stop() {
        if (users > 0) users--
        if (users > 0 || !started) return
        started = false
        manager?.removeOnActiveSessionsChangedListener(sessionsListener)
        controllers.forEach { runCatching { it.unregisterCallback(callback) } }
        controllers = emptyList()
        chosen = null
        manager = null
        appContext = null
        info.value = null
    }

    private fun reload() {
        val m = manager ?: return
        val c = component ?: return
        runCatching { track(m.getActiveSessions(c)) }
    }

    private fun track(list: List<MediaController>) {
        controllers.forEach { runCatching { it.unregisterCallback(callback) } }
        // Tutte le sessioni: quella di CarWeb stesso (la sua pagina o il suo lettore) si tiene o si scarta in [visible]
        controllers = list
        controllers.forEach { it.registerCallback(callback, main) }
        refresh()
    }

    /**
     * La sessione di CarWeb stesso (il video di YouTube in una scheda, CarWeb Media) non è «la musica del telefono», e con
     * Android Auto lo mostra già il suo player. In modalità diretta non c'è il cockpit: la barra, il salvaschermo e l'auto la
     * vogliono (richiesta dell'utente, 21/12/2026: il video di YouTube non mostrava niente né con i tasti).
     */
    private fun visible(list: List<MediaController>): List<MediaController> =
        if (com.fcaronte.aabrowser.direct.DirectState.active.value) list else list.filter { it.packageName != ownPackage }

    /** Ricalcola cosa mostrare (per esempio quando la modalità diretta comincia). Dal thread principale. */
    fun recompute() { if (started) refresh() }

    private fun refresh() {
        val shown = visible(controllers)
        val pick = pickOf(shown)
        if (pick == null && shown.isNotEmpty()) {
            // Solo numeri: perché con delle sessioni aperte non se ne sceglie nessuna
            val states = shown.joinToString(",") { (it.playbackState?.state ?: -1).toString() + if (hasTitle(it)) "t" else "-" }
            if (states != lastNoPick) {
                lastNoPick = states
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("NowPlaying", "no session chosen among ${shown.size}: states(titled t) $states")
            }
        }
        chosen = pick
        info.value = pick?.let { describe(appContext, it) }
        val now = info.value
        listeners.forEach { runCatching { it(now) } }
    }

    private var appContext: Context? = null
    private var lastNoPick = ""

    /**
     * Quello che suona; se nessuno, uno in pausa da poco (si può riprendere). Una sessione ferma, finita o in pausa da molto non
     * conta: Android tiene in memoria anche il video di YouTube chiuso, e mostrarlo sembrava un brano in corso (21/12/2026).
     * [onlyPlaying]: solo quello che suona adesso (salvaschermo).
     */
    private fun pickOf(list: List<MediaController>, onlyPlaying: Boolean = false): MediaController? =
        // Una sessione che suona ma non ha ancora un titolo (la sessione di CarWeb che ascolta, un'app che cambia brano) non deve
        // nascondere quella che ce l'ha: prima il registro mostrava «nothing playing» con Spotify in riproduzione (21/12/2026)
        list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING && hasTitle(it) }
            ?: if (onlyPlaying) null else list.firstOrNull { recentlyPaused(it) }

    private fun hasTitle(controller: MediaController): Boolean =
        !controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()

    private fun recentlyPaused(controller: MediaController): Boolean {
        val state = controller.playbackState ?: return false
        if (state.state != PlaybackState.STATE_PAUSED) return false
        if (controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == null) return false
        return SystemClock.elapsedRealtime() - state.lastPositionUpdateTime < PAUSED_SHOWN_MS
    }

    private const val PAUSED_SHOWN_MS = 10 * 60_000L

    private fun describe(context: Context?, pick: MediaController): Info? {
        val metadata = pick.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
        if (title.isNullOrBlank()) return null
        val app = runCatching {
            context?.packageManager?.let { it.getApplicationLabel(it.getApplicationInfo(pick.packageName, 0)).toString() }
        }.getOrNull().orEmpty()
        return Info(
            title = title,
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
            art = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART),
            playing = pick.playbackState?.state == PlaybackState.STATE_PLAYING,
            app = app,
            pkg = pick.packageName,
        )
    }

    /**
     * Una lettura sola, senza ascoltare (per il salvaschermo, anche con Android Auto classico): null se non suona niente o se
     * manca l'accesso alle notifiche.
     */
    fun snapshot(context: Context): Info? {
        if (!PhoneApi.hasAccess(context)) return null
        val app = context.applicationContext
        return runCatching {
            val m = app.getSystemService(MediaSessionManager::class.java)
            val list = m.getActiveSessions(ComponentName(app, MessageListener::class.java)).let { all -> if (com.fcaronte.aabrowser.direct.DirectState.active.value) all else all.filter { it.packageName != app.packageName } }
            pickOf(list, onlyPlaying = true)?.let { describe(app, it) }
        }.getOrNull()
    }

    // Il lettore che abbiamo fermato noi alla fine di una sessione: riparte se l'auto si ricollega subito
    private var pausedByUs: MediaController? = null

    /**
     * Ferma quello che suona sul telefono (Spotify, YouTube…): finita la sessione con l'auto, senza la cattura l'audio uscirebbe
     * dall'altoparlante del telefono. Ricorda quale, per [resumePaused]. Serve l'accesso alle notifiche; false se non c'era niente.
     */
    fun pausePlaying(context: Context): Boolean {
        if (!PhoneApi.hasAccess(context)) return false
        val app = context.applicationContext
        return runCatching {
            val m = app.getSystemService(MediaSessionManager::class.java)
            val playing = m.getActiveSessions(ComponentName(app, MessageListener::class.java))
                .filter { it.packageName != app.packageName }
                .firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: return@runCatching false
            playing.transportControls.pause()
            pausedByUs = playing
            DiagnosticLog.i("NowPlaying", "the session ended while a phone app played: paused it")
            true
        }.getOrDefault(false)
    }

    /** Fa ripartire il lettore fermato da [pausePlaying] (l'auto si è ricollegata); non fa niente se non l'abbiamo fermato noi. */
    fun resumePaused() {
        val controller = pausedByUs ?: return
        pausedByUs = null
        runCatching { controller.transportControls.play() }
    }

    fun previous() { chosen?.transportControls?.skipToPrevious() }
    fun next() { chosen?.transportControls?.skipToNext() }
    fun playPause() {
        val c = chosen ?: return
        if (c.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause() else c.transportControls.play()
    }
}

/** La barra «in riproduzione» della home: solo in modalità diretta, solo se qualcosa è in riproduzione o in pausa sul telefono. */
@Composable
internal fun NowPlayingBar(modifier: Modifier = Modifier, onOpen: (NowPlaying.Info) -> Unit = {}) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        NowPlaying.start(context)
        onDispose { NowPlaying.stop() }
    }
    val info by NowPlaying.info
    val now = info ?: return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Il tocco sulla copertina e sul titolo apre la scheda o l'app che sta suonando
        Row(
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { onOpen(now) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
        now.art?.let {
            Image(
                bitmap = it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(now.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val sub = listOf(now.artist, now.app).filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotEmpty()) {
                Text(
                    sub, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
        }
        val tint = MaterialTheme.colorScheme.onSurfaceVariant
        IconButton(onClick = { NowPlaying.previous() }) { Icon(Icons.Default.SkipPrevious, null, tint = tint) }
        IconButton(onClick = { NowPlaying.playPause() }) {
            Icon(if (now.playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, tint = tint)
        }
        IconButton(onClick = { NowPlaying.next() }) { Icon(Icons.Default.SkipNext, null, tint = tint) }
    }
}
