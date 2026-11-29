package com.fcaronte.aabrowser.voice

import android.os.SystemClock
import com.fcaronte.aabrowser.mediaservice.MediaFocusManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog

/**
 * Smista i comandi vocali che non arrivano dal tasto microfono di una schermata: "Ok Google, metti … su AABrowser"
 * (Assistente e Gemini, tramite CarMediaService o MEDIA_PLAY_FROM_SEARCH), i link condivisi dal telefono con
 * "Condividi su CarWeb" e la prova da adb delle build di debug. La Main e la Wide si registrano finché sono aperte; senza
 * nessuna delle due il comando aspetta per un po' quella che si apre. La Main può essere aperta due volte, sul
 * telefono e in auto: vale quella in auto. Tiene anche le ricerche di YouTube da far partire (primo risultato).
 *
 * Solo dal thread principale.
 */
object VoiceCommandRouter {

    private const val TAG = "VoiceCommandRouter"

    /** Diagnosi dei comandi da Gemini e dall'Assistente, dalla sessione media all'esecuzione (solo build di debug). */
    const val DEBUG_TAG = "CarWebVoiceDebug"

    // Un comando senza schermate aperte vale ancora per così (es. la Main che si sta aprendo)
    private const val PENDING_MS = 60_000L

    // La pagina dei risultati deve arrivare entro questo tempo, poi non parte più niente da sola
    private const val PLAY_FIRST_MS = 30_000L

    enum class Target { MAIN, WIDE }

    fun interface Executor {
        fun execute(command: VoiceCommands.Command)
    }

    private class Registration(
        val target: Target,
        val inCar: Boolean,
        val isInForeground: () -> Boolean,
        val executor: Executor,
        val openMain: (() -> Unit)?,
        val listen: (() -> Unit)?
    )

    // In ordine di apertura
    private val registrations = ArrayList<Registration>()
    private var pending: VoiceCommands.Command? = null
    private var pendingCarOnly = false
    private var pendingTarget: Target? = null
    private var pendingAt = 0L
    private val playFirstRequests = HashMap<Target, Long>()
    private val autoplayRequests = HashMap<Target, Long>()

    /**
     * La Main o la Wide è aperta: riceve i comandi (e quello in attesa, se c'è). [inCar] = sullo schermo dell'auto (la
     * Main può essere anche sul telefono). [listen] fa partire il suo microfono dei comandi vocali (doppio tocco su ⏮
     * al volante). [openMain] (la Wide) apre la Main in auto.
     */
    fun register(
        target: Target,
        inCar: Boolean,
        isInForeground: () -> Boolean,
        executor: Executor,
        openMain: (() -> Unit)? = null,
        listen: (() -> Unit)? = null
    ) {
        registrations.removeAll { it.executor === executor }
        registrations.add(Registration(target, inCar, isInForeground, executor, openMain, listen))
        val waiting = pending ?: return
        if (pendingCarOnly && !inCar) return
        if (pendingTarget != null && pendingTarget != target) return
        pending = null
        if (SystemClock.uptimeMillis() - pendingAt <= PENDING_MS) {
            AppLog.d(TAG, "Pending command delivered to $target")
            executor.execute(waiting)
        }
    }

    fun unregister(target: Target, executor: Executor) {
        registrations.removeAll { it.target == target && it.executor === executor }
    }

    // La schermata [target] aperta: quella in auto se c'è, altrimenti quella del telefono (non con [carOnly])
    private fun registered(target: Target, carOnly: Boolean = false): Registration? =
        registrations.lastOrNull { it.target == target && it.inCar }
            ?: registrations.takeUnless { carOnly }?.lastOrNull { it.target == target }

    /**
     * Link o file condiviso dal telefono collegato all'auto ("Condividi su CarWeb"): nella Wide solo se è lei davanti,
     * altrimenti nella Main. Con la sola Wide aperta e dietro un'altra schermata, la Wide apre la Main e il link la
     * aspetta. false = nessuna app aperta, il link aspetta quella che si apre.
     */
    fun openInCar(url: String, label: String? = null): Boolean {
        val command = VoiceCommands.Command.OpenLink(url, label)
        val main = registered(Target.MAIN, carOnly = true)
        val wide = registered(Target.WIDE, carOnly = true)
        val target = shareTarget(
            mainOpen = main != null,
            mainInFront = main?.isInForeground?.invoke() == true,
            wideInFront = wide?.isInForeground?.invoke() == true
        )
        if (target != null) return dispatch(command, target, carOnly = true)
        val openMain = wide?.openMain ?: return dispatch(command, carOnly = true)
        AppLog.d(TAG, "Shared link: the Wide opens the Main")
        keepPending(command, carOnly = true, target = Target.MAIN)
        openMain()
        return true
    }

    /** L'app in auto che riceve subito un link condiviso; null = la Main non è aperta e la Wide non è davanti. */
    internal fun shareTarget(mainOpen: Boolean, mainInFront: Boolean, wideInFront: Boolean): Target? = when {
        mainInFront -> Target.MAIN
        wideInFront -> Target.WIDE
        mainOpen -> Target.MAIN
        else -> null
    }

    /** Link o file condiviso lontano dall'auto: nella Main del telefono, che aspetta se si sta ancora aprendo. */
    fun openOnPhone(url: String, label: String? = null): Boolean =
        dispatch(VoiceCommands.Command.OpenLink(url, label), Target.MAIN)

    /**
     * "Ok Google, metti … su AABrowser". false = nessuna schermata aperta: il comando resta in attesa
     * di quella che si apre e chi chiama può avvisare l'utente.
     */
    fun fromAssistant(query: String?): Boolean {
        val command = VoiceCommands.forAssistant(query)
        AppLog.d(DEBUG_TAG, "fromAssistant: command=$command")
        return dispatch(command)
    }

    // Quando la Wide ha dato lei una destinazione ad Android Auto: la richiesta che ne ritorna non va ripresa come nuova
    @Volatile private var ownNavigationAt = 0L

    fun noteOwnNavigation() {
        ownNavigationAt = SystemClock.uptimeMillis()
    }

    fun isOwnNavigation(): Boolean = SystemClock.uptimeMillis() - ownNavigationAt < 8_000L

    /**
     * Doppio tocco su ⏮ al volante: il microfono dei comandi vocali sulla schermata più adatta (come per
     * l'Assistente), a prescindere da chi ha il player. false = nessuna schermata aperta.
     */
    fun startListening(): Boolean {
        val target = choose() ?: return false
        val listen = registered(target)?.listen ?: return false
        AppLog.d(TAG, "Voice command listening on $target")
        listen()
        return true
    }

    /** Esegue [command] sulla schermata indicata, o sulla più adatta. [carOnly]: solo su quelle dell'auto. */
    fun dispatch(command: VoiceCommands.Command, target: Target? = null, carOnly: Boolean = false): Boolean {
        val chosen = target?.takeIf { registered(it, carOnly) != null } ?: choose(carOnly)
        val registration = chosen?.let { registered(it, carOnly) }
        AppLog.d(DEBUG_TAG, "dispatch: asked=$target chosen=$chosen open=${registrations.map { "${it.target}${if (it.inCar) "" else " (phone)"}" }}")
        if (registration == null) {
            AppLog.d(TAG, "No screen open: command kept for ${PENDING_MS / 1000} s")
            AppLog.d(DEBUG_TAG, "dispatch: no screen open, command pending")
            keepPending(command, carOnly)
            return false
        }
        AppLog.d(TAG, "Command ${command::class.simpleName} to $chosen")
        registration.executor.execute(command)
        return true
    }

    // [target]: solo quella schermata prende il comando in attesa
    private fun keepPending(command: VoiceCommands.Command, carOnly: Boolean, target: Target? = null) {
        pending = command
        pendingCarOnly = carOnly
        pendingTarget = target
        pendingAt = SystemClock.uptimeMillis()
    }

    // Quella in primo piano; altrimenti quella che ha il player di Android Auto; altrimenti la Wide (in auto). Con
    // "Il tocco sul player apre CarWeb" prima di tutto quella che apre il tocco sul player: la Main, tranne quando suona
    // la Wide. La Wide risulta in primo piano anche quando sta solo nella mappa della schermata principale di Android
    // Auto, e il microfono del player e il doppio tocco al volante andavano sempre a lei
    private fun choose(carOnly: Boolean = false): Target? {
        val owner = when (MediaFocusManager.getActiveSource()) {
            MediaFocusManager.Source.WIDE_APP -> Target.WIDE
            MediaFocusManager.Source.MAIN_APP -> Target.MAIN
            null -> null
        }
        if (AppSettings.playerCardOpensMain.value) {
            val card = if (owner == Target.WIDE) Target.WIDE else Target.MAIN
            if (registered(card, carOnly) != null) return card
        }
        Target.entries.firstOrNull { registered(it, carOnly)?.isInForeground?.invoke() == true }?.let { return it }
        if (owner != null && registered(owner, carOnly) != null) return owner
        return listOf(Target.WIDE, Target.MAIN).firstOrNull { registered(it, carOnly) != null }
    }

    /** Il prossimo caricamento di una ricerca di YouTube o YouTube Music su [target] fa partire il primo risultato. */
    fun requestPlayFirstResult(target: Target) {
        playFirstRequests[target] = SystemClock.uptimeMillis()
    }

    /** Pagina finita su [target]: true, una volta sola, se è la ricerca da far partire. */
    fun consumePlayFirstResult(target: Target, url: String?): Boolean {
        val requestedAt = playFirstRequests[target] ?: return false
        if (SystemClock.uptimeMillis() - requestedAt > PLAY_FIRST_MS) {
            playFirstRequests.remove(target)
            return false
        }
        if (!VoiceCommands.isSearchResultsPage(url)) return false
        playFirstRequests.remove(target)
        return true
    }

    // Siti che non prendono la ricerca dall'indirizzo (Spotify): il testo si scrive nel campo a pagina caricata
    private class SearchFill(val query: String, val at: Long, val play: Boolean) { var attempts = 0 }
    private val searchFills = HashMap<Target, SearchFill>()

    fun requestSearchFill(target: Target, query: String, play: Boolean = false) {
        android.util.Log.i(TAG, "Spotify search requested on $target (play=$play)")
        searchFills[target] = SearchFill(query, SystemClock.uptimeMillis(), play)
    }

    /**
     * Pagina finita su [target]: il testo da scrivere nel campo di ricerca; null se non serve. Fino a 3 volte: il sito può ricaricarsi
     * (reindirizzamenti) e uccidere lo script della volta prima.
     */
    fun consumeSearchFill(target: Target, url: String?): Pair<String, Boolean>? {
        val fill = searchFills[target] ?: return null
        if (SystemClock.uptimeMillis() - fill.at > PLAY_FIRST_MS) {
            searchFills.remove(target)
            return null
        }
        if (!VoiceCommands.needsSearchFill(url)) return null
        fill.attempts++
        if (fill.attempts >= 2) searchFills.remove(target)
        android.util.Log.i(TAG, "Spotify page loaded on $target (attempt ${fill.attempts}): filling the search field")
        return fill.query to fill.play
    }

    /** Il prossimo video di YouTube che si apre su [target] parte da solo (link condiviso dal telefono). */
    fun requestAutoplay(target: Target) {
        autoplayRequests[target] = SystemClock.uptimeMillis()
    }

    /** Pagina iniziata su [target]: true, una volta sola, se è il video da far partire. */
    fun consumeAutoplay(target: Target, url: String?): Boolean {
        val requestedAt = autoplayRequests[target] ?: return false
        if (SystemClock.uptimeMillis() - requestedAt > PLAY_FIRST_MS) {
            autoplayRequests.remove(target)
            return false
        }
        if (!VoiceCommands.isYouTubeUrl(url)) return false
        autoplayRequests.remove(target)
        return true
    }

    private val resumeRequests = HashMap<Target, Pair<String, Long>>()

    /** Indirizzi che la Main sa riprendere da soli alla riapertura: video di YouTube e YouTube Music, pagine di Spotify, le pagine di CarWeb Media (Media, TV, Radio, Podcast). */
    fun isResumable(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        val host = try { java.net.URI(url).host?.lowercase() } catch (_: Exception) { null } ?: return false
        return (VoiceCommands.isYouTubeUrl(url) && url.contains("/watch")) || host == "open.spotify.com" ||
            VoiceCommands.mediaSectionOf(url) != null
    }

    /**
     * Qualunque pagina web può essere riaperta alla riconnessione (è il punto d'ascolto che decide): `isResumable` sono i siti che
     * sappiamo riprendere con precisione (YouTube dal punto, Spotify, CarWeb Media), gli altri si riaprono e si preme play.
     */
    fun isResumableSite(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        val uri = try { java.net.URI(url) } catch (_: Exception) { return false }
        return (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
    }

    /** La Main riapre [url] per riprendere la riproduzione: la pagina di quel sito parte da sola (anche senza tocco). */
    fun requestResume(target: Target, url: String) {
        val host = try { java.net.URI(url).host?.lowercase() } catch (_: Exception) { null } ?: return
        resumeRequests[target] = host to SystemClock.uptimeMillis()
    }

    /** true se [url] è del sito che la Main sta riprendendo (valido 60 s dalla richiesta). */
    fun isResumeTarget(target: Target, url: String?): Boolean {
        val (host, at) = resumeRequests[target] ?: return false
        if (SystemClock.uptimeMillis() - at > 60_000L) {
            resumeRequests.remove(target)
            return false
        }
        val pageHost = try { java.net.URI(url ?: return false).host?.lowercase() } catch (_: Exception) { null }
        return pageHost == host
    }

    /** Come [isResumeTarget], ma la richiesta si consuma: la prima pagina che la prende la serve, le altre della stessa scheda no. */
    @Synchronized
    fun takeResume(target: Target, url: String?): Boolean {
        if (!isResumeTarget(target, url)) return false
        resumeRequests.remove(target)
        return true
    }

    /** Pagina finita di caricare: la richiesta di ripresa è servita (una volta sola). */
    fun finishResume(target: Target) {
        resumeRequests.remove(target)
    }

    /** C'è una ricerca da far partire su [target] (la pagina dei risultati non è ancora arrivata). */
    fun isPlayFirstPending(target: Target): Boolean {
        val requestedAt = playFirstRequests[target] ?: return false
        return SystemClock.uptimeMillis() - requestedAt <= PLAY_FIRST_MS
    }
}
