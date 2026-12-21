package com.fcaronte.aabrowser.voice

import com.fcaronte.aabrowser.model.FavoriteSite
import java.net.URI
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import com.fcaronte.aabrowser.web.UrlUtils

/**
 * Comandi vocali: tasto microfono della Main (barra delle schede e menu) e della Wide (sidebar o tasti in alto),
 * e "Ok Google, metti … su AABrowser" (CarMediaService.onPlayFromSearch).
 *
 * Frasi a schema, non linguaggio libero. Valgono le lingue dell'app tutte insieme: il riconoscimento ascolta
 * nella lingua del telefono, che può non essere quella dell'app ("forza inglese"). Quello che non è un comando
 * diventa una ricerca, sul sito aperto quando si può.
 */
object VoiceCommands {

    /** Le pagine di CarWeb Media. */
    enum class MediaSection { MEDIA, TV, RADIO, PODCAST }

    /** Telefono e messaggi (pagina Telefono): cosa chiede il comando vocale. */
    enum class PhoneAction { ANSWER, HANGUP, CALL, READ, READ_FROM, REPLY, VOICE_NOTE }

    sealed interface Command {
        /** "cerca …": sul sito aperto se si può (YouTube, ...), altrimenti col motore di ricerca. */
        data class Search(val query: String) : Command
        /** "cerca … su Google": sempre col motore di ricerca. */
        data class WebSearch(val query: String) : Command
        /** "cerca … su Amazon", "cerca su Wikipedia …": sul sito detto (se non è un sito, una ricerca normale). */
        data class SiteSearch(val site: String, val query: String) : Command
        data class YouTubeSearch(val query: String) : Command
        data class YouTubePlay(val query: String) : Command
        data class YouTubeMusicSearch(val query: String) : Command
        data class YouTubeMusicPlay(val query: String) : Command
        /** «metti … su Spotify»: la ricerca e, se il primo risultato è abbastanza preciso, parte da solo. */
        data class SpotifyPlay(val query: String) : Command
        /** "metti …": YouTube, o YouTube Music se è quello aperto; sulle pagine di CarWeb Media, quella aperta. */
        data class Play(val query: String) : Command
        /** "guarda …": un canale della TV, altrimenti come [Play]. */
        data class Watch(val query: String) : Command
        /** "metti … alla radio", "guarda … in tv", "cerca … su media": [play] = parte il risultato migliore. */
        data class MediaRequest(val section: MediaSection, val query: String, val play: Boolean) : Command
        /** "apri …": un preferito per nome, altrimenti un indirizzo, altrimenti una ricerca. */
        data class Open(val target: String) : Command
        data class Navigate(val destination: String) : Command
        data object Back : Command
        data object Reload : Command
        data object Home : Command
        /** "rispondi", "rifiuta", "chiama Marco", "leggi i messaggi", "rispondi a Marco": [who] = il nome o il numero, se c'è. */
        data class Phone(val action: PhoneAction, val who: String = "") : Command
        data object Pause : Command
        data object Resume : Command
        data object Next : Command
        data object Previous : Command
        /** Nessuno schema: la frase intera si cerca come con [Search]. */
        data class Unmatched(val text: String) : Command
        /** Un link condiviso dal telefono con "Condividi su CarWeb" (non è una frase detta). */
        data class OpenLink(val url: String, val label: String? = null) : Command
        /** «Chiedi a <app> …»: il testo comincia con il nome di un'app del telefono, il resto è la domanda. */
        data class Ask(val text: String) : Command
        data class Volume(val up: Boolean) : Command
        data class Say(val what: SayKind) : Command
        object Saver : Command
    }

    /** Cosa dice a voce CarWeb da solo (senza aprire niente). */
    enum class SayKind { TIME, WEATHER }

    /** Cosa fare, uguale per la Main e la Wide: ognuna poi lo esegue a modo suo. */
    sealed interface Plan {
        /** Carica [url]. [playFirst]: alla pagina dei risultati parte il primo (YouTube e YouTube Music). */
        data class Load(
            val url: String,
            val label: String,
            val kind: LoadKind,
            val playFirst: Boolean = false,
            val favorite: FavoriteSite? = null,
            /** Ricerca su un sito ([LoadKind.SITE]): il suo nome, per il messaggio. */
            val siteName: String? = null,
            /** Il video aperto parte da solo, anche con la riproduzione automatica spenta (link condiviso). */
            val autoplay: Boolean = false,
            /** Spotify: scritto il testo nel campo, parte il primo risultato se è abbastanza preciso. */
            val spotifyPlay: Boolean = false
        ) : Plan
        data class Navigate(val destination: String) : Plan
        data class Player(val action: PlayerAction) : Plan
        /**
         * Un'app del telefono sullo schermo dell'auto (con Shizuku): [spoken] è il nome detto (per [ask] il nome seguito dalla
         * domanda). Se non c'è un'app così o manca Shizuku si esegue [fallback].
         */
        data class App(val spoken: String, val ask: Boolean, val fallback: Plan? = null) : Plan
        data class Volume(val up: Boolean) : Plan
        data class Say(val what: SayKind) : Plan
        object Saver : Plan
        /**
         * Una pagina di CarWeb Media (MediaVoice le porta la richiesta). [query] null = solo la pagina, o con [play] quello
         * che aveva in riproduzione; [action]: un tasto del player, quando il player di Android Auto non è di nessuno.
         * [fallback]: la pagina è stata dedotta dalla frase ("metti radio ga ga"), se non trova niente si fa questo.
         */
        data class Media(
            val section: MediaSection,
            val query: String? = null,
            val play: Boolean = false,
            val action: PlayerAction? = null,
            val fallback: Command? = null
        ) : Plan
        data object Back : Plan
        data object Reload : Plan
        data object Home : Plan
        data class Phone(val action: PhoneAction, val who: String) : Plan
    }

    /** Per il messaggio che conferma il comando. */
    enum class LoadKind { YOUTUBE, YOUTUBE_MUSIC, SEARCH, SITE, PAGE, LINK }

    enum class PlayerAction { PLAY, PAUSE, NEXT, PREVIOUS }

    // In ordine di priorità: prima i comandi di una parola (frase intera), poi i più specifici
    // ("… su YouTube Music" prima di "… su YouTube", "metti … su YouTube" prima di "… su YouTube"). La ricerca su un
    // sito viene prima di quella web: "cerca su google maps …" è Google Maps, "cerca … su google" torna web ([WEB_NAMES])
    internal enum class Kind {
        // Telefono e messaggi: frasi intere, prima di tutto ("rispondi" non deve diventare una ricerca)
        PHONE_ANSWER, PHONE_HANGUP, PHONE_CALL, MESSAGES_VOICE, MESSAGES_READ, MESSAGES_READ_FROM, MESSAGES_REPLY,
        // Frasi intere, subito dopo: il volume, l'ora e il meteo a voce, e «chiedi a <app> …»
        VOLUME_UP, VOLUME_DOWN, SAY_TIME, SAY_WEATHER, SAVER, ASK_APP,
        BACK, RELOAD, HOME, PAUSE, RESUME, NEXT, PREVIOUS,
        SPOTIFY_PLAY, MUSIC_PLAY, MUSIC_SEARCH, YOUTUBE_PLAY, YOUTUBE_SEARCH,
        RADIO_PLAY, RADIO_SEARCH, TV_PLAY, TV_SEARCH, MEDIA_PLAY, MEDIA_SEARCH, PODCAST_PLAY, PODCAST_SEARCH,
        NAVIGATE, SITE_SEARCH, WEB_SEARCH, OPEN, SEARCH, WATCH, PLAY
    }

    private val PHRASES: Map<Kind, List<String>> get() = VoicePhrases.ALL

    private val ALIASES: List<Pair<Regex, String>> get() = VoiceAliases.ALL


    private val ARABIC_MARKS = Regex("[\\u064B-\\u0652\\u0670\\u0640]")
    private val EDGE_PUNCTUATION = Regex("^[\\p{P}\\p{S}\\s]+|[\\p{P}\\p{S}\\s]+$")
    private val SPACES = Regex("\\s+")
    private val QUOTES = Regex("^[\"'«»“”„‘’]+|[\"'«»“”„‘’]+$")

    /** [slots]: le parti libere nell'ordine dello schema; [siteBeforeQuery]: "{site} {q}" senza niente in mezzo. */
    private class Rule(val kind: Kind, val regex: Regex, val slots: List<String>, val siteBeforeQuery: Boolean)

    // Nello stesso comando prima gli schemi con più testo fisso: "search for {q} on {site}" deve vincere su
    // "search {q} on {site}", che altrimenti cercherebbe "for …"
    private val RULES: List<Rule> by lazy {
        Kind.entries.flatMap { kind ->
            PHRASES[kind].orEmpty()
                .sortedByDescending { it.replace("{q}", "").replace("{site}", "").length }
                .map { compile(kind, it) }
        }
    }

    /** Il primo comando riconosciuto tra le trascrizioni (la più probabile per prima), altrimenti la prima. */
    fun parse(alternatives: List<String>): Command {
        val parsed = alternatives.asSequence().map(::parse)
        return parsed.firstOrNull { it !is Command.Unmatched } ?: parse(alternatives.firstOrNull().orEmpty())
    }

    fun parse(text: String): Command {
        val normalized = normalize(text)
        if (normalized.isEmpty()) return Command.Unmatched("")
        for (rule in RULES) {
            val match = rule.regex.matchEntire(normalized) ?: continue
            val values = rule.slots.withIndex().associate { (i, slot) -> slot to cleanQuery(match.groupValues[i + 1]) }
            if (values.values.any { it.isEmpty() }) continue
            return toCommand(rule, values) ?: continue
        }
        return Command.Unmatched(normalized)
    }

    /**
     * "Ok Google, metti … su AABrowser": arriva solo quello da riprodurre. Vuoto = riprendi; una frase che è già
     * un comando (es. "… su YouTube Music") vale come tale, il resto si riproduce.
     */
    fun forAssistant(query: String?): Command {
        val text = query?.trim().orEmpty()
        if (text.isEmpty()) return Command.Resume
        return when (val command = parse(text)) {
            is Command.Unmatched -> Command.Play(cleanQuery(text))
            is Command.Search -> Command.Play(command.query)
            else -> command
        }
    }

    private fun toCommand(rule: Rule, values: Map<String, String>): Command? {
        val q = values["q"].orEmpty()
        return when (rule.kind) {
            Kind.SITE_SEARCH -> {
                // "cerca su amazon cuffie bluetooth": dove finisce il nome del sito ("google maps" ha due parole)
                val (site, query) = if (rule.siteBeforeQuery) {
                    splitSiteFirst("${values["site"].orEmpty()} $q") ?: return null
                } else {
                    values["site"].orEmpty() to q
                }
                val section = sectionNamed(site)
                when {
                    section != null -> Command.MediaRequest(section, query, play = false)
                    site in WEB_NAMES -> Command.WebSearch(query)
                    else -> Command.SiteSearch(site, query)
                }
            }
            else -> toCommand(rule.kind, q)
        }
    }

    private fun toCommand(kind: Kind, q: String): Command = when (kind) {
        Kind.PHONE_ANSWER -> Command.Phone(PhoneAction.ANSWER)
        Kind.PHONE_HANGUP -> Command.Phone(PhoneAction.HANGUP)
        Kind.PHONE_CALL -> Command.Phone(PhoneAction.CALL, q)
        Kind.MESSAGES_VOICE -> Command.Phone(PhoneAction.VOICE_NOTE, q)
        Kind.MESSAGES_READ -> Command.Phone(PhoneAction.READ)
        Kind.MESSAGES_READ_FROM -> Command.Phone(PhoneAction.READ_FROM, q)
        Kind.MESSAGES_REPLY -> Command.Phone(PhoneAction.REPLY, q)
        Kind.VOLUME_UP -> Command.Volume(true)
        Kind.VOLUME_DOWN -> Command.Volume(false)
        Kind.SAY_TIME -> Command.Say(SayKind.TIME)
        Kind.SAY_WEATHER -> Command.Say(SayKind.WEATHER)
        Kind.SAVER -> Command.Saver
        Kind.ASK_APP -> Command.Ask(q)
        Kind.BACK -> Command.Back
        Kind.RELOAD -> Command.Reload
        Kind.HOME -> Command.Home
        Kind.PAUSE -> Command.Pause
        Kind.RESUME -> Command.Resume
        Kind.NEXT -> Command.Next
        Kind.PREVIOUS -> Command.Previous
        Kind.SPOTIFY_PLAY -> Command.SpotifyPlay(q)
        Kind.MUSIC_PLAY -> Command.YouTubeMusicPlay(q)
        Kind.MUSIC_SEARCH -> Command.YouTubeMusicSearch(q)
        Kind.YOUTUBE_PLAY -> Command.YouTubePlay(q)
        Kind.YOUTUBE_SEARCH -> Command.YouTubeSearch(q)
        Kind.RADIO_PLAY -> Command.MediaRequest(MediaSection.RADIO, q, play = true)
        Kind.RADIO_SEARCH -> Command.MediaRequest(MediaSection.RADIO, q, play = false)
        Kind.TV_PLAY -> Command.MediaRequest(MediaSection.TV, q, play = true)
        Kind.TV_SEARCH -> Command.MediaRequest(MediaSection.TV, q, play = false)
        Kind.MEDIA_PLAY -> Command.MediaRequest(MediaSection.MEDIA, q, play = true)
        Kind.MEDIA_SEARCH -> Command.MediaRequest(MediaSection.MEDIA, q, play = false)
        Kind.PODCAST_PLAY -> Command.MediaRequest(MediaSection.PODCAST, q, play = true)
        Kind.PODCAST_SEARCH -> Command.MediaRequest(MediaSection.PODCAST, q, play = false)
        Kind.NAVIGATE -> Command.Navigate(q)
        Kind.WEB_SEARCH -> Command.WebSearch(q)
        Kind.SITE_SEARCH -> Command.Search(q)
        Kind.OPEN -> Command.Open(q)
        Kind.SEARCH -> Command.Search(q)
        Kind.WATCH -> Command.Watch(q)
        Kind.PLAY -> Command.Play(q)
    }

    /**
     * Cosa fare. [currentUrl] = pagina aperta (decide YouTube o YouTube Music e la ricerca sul sito);
     * [webSearchUrl] = ricerca col motore scelto; [siteSearchUrl] = ricerca sul sito aperto quando lo permette;
     * [playerOwned] = il player di Android Auto è di una pagina, che riceve i suoi tasti. Sennò i tasti detti a voce
     * vanno alla pagina di CarWeb Media aperta: può non aver ancora suonato niente.
     */
    fun plan(
        command: Command,
        currentUrl: String?,
        favorites: List<FavoriteSite>,
        webSearchUrl: (String) -> String,
        siteSearchUrl: (String) -> String = { q -> defaultSiteSearchUrl(currentUrl, q, webSearchUrl) },
        playerOwned: Boolean = true
    ): Plan = when (command) {
        is Command.Search -> mediaSectionOf(currentUrl)?.let { Plan.Media(it, command.query) }
            ?: searchPlan(siteSearchUrl(command.query), command.query)
        is Command.Phone -> Plan.Phone(command.action, command.who)
        is Command.Volume -> Plan.Volume(command.up)
        is Command.Say -> Plan.Say(command.what)
        is Command.Saver -> Plan.Saver
        is Command.Ask -> Plan.App(command.text, ask = true, fallback = Plan.Load(webSearchUrl(command.text), command.text, LoadKind.SEARCH))
        is Command.Unmatched -> unmatchedPlan(command.text, currentUrl, siteSearchUrl)
        is Command.MediaRequest -> Plan.Media(command.section, command.query, command.play)
        is Command.WebSearch -> Plan.Load(webSearchUrl(command.query), command.query, LoadKind.SEARCH)
        is Command.SiteSearch -> sitePlan(command, favorites, webSearchUrl)
            ?: "${command.query} ${command.site}".let { searchPlan(siteSearchUrl(it), it) }
        is Command.YouTubeSearch -> Plan.Load(youTubeSearchUrl(command.query), command.query, LoadKind.YOUTUBE)
        is Command.YouTubePlay -> Plan.Load(youTubeSearchUrl(command.query), command.query, LoadKind.YOUTUBE, playFirst = true)
        is Command.YouTubeMusicSearch ->
            Plan.Load(youTubeMusicSearchUrl(command.query), command.query, LoadKind.YOUTUBE_MUSIC)
        is Command.YouTubeMusicPlay ->
            Plan.Load(youTubeMusicSearchUrl(command.query), command.query, LoadKind.YOUTUBE_MUSIC, playFirst = true)
        is Command.SpotifyPlay ->
            Plan.Load("https://open.spotify.com/search/${encode(command.query)}", command.query, LoadKind.SITE, siteName = "Spotify", spotifyPlay = true)
        is Command.Play -> playPlan(command.query, currentUrl)
        is Command.Watch -> watchPlan(command.query, currentUrl)
        is Command.Open -> {
            val favorite = findFavorite(command.target, favorites)
            val address = if (favorite == null) addressOf(command.target) else null
            val section = sectionNamed(command.target)
            val implied = impliedSection(command.target)
            when {
                favorite != null -> Plan.Load(favorite.url, favorite.name, LoadKind.PAGE, favorite = favorite)
                address != null -> Plan.Load(address, command.target, LoadKind.PAGE)
                section != null -> Plan.Media(section)
                implied != null -> Plan.Media(implied, command.target, play = true, fallback = Command.WebSearch(command.target))
                // Non è un preferito, un indirizzo né una sezione: forse un'app del telefono (con Shizuku), altrimenti la ricerca
                else -> Plan.App(command.target, ask = false, fallback = searchPlan(siteSearchUrl(command.target), command.target))
            }
        }
        is Command.Navigate -> Plan.Navigate(command.destination)
        Command.Back -> Plan.Back
        Command.Reload -> Plan.Reload
        Command.Home -> Plan.Home
        Command.Pause -> playerPlan(PlayerAction.PAUSE, currentUrl, playerOwned)
        Command.Resume -> playerPlan(PlayerAction.PLAY, currentUrl, playerOwned)
        Command.Next -> playerPlan(PlayerAction.NEXT, currentUrl, playerOwned)
        Command.Previous -> playerPlan(PlayerAction.PREVIOUS, currentUrl, playerOwned)
        is Command.OpenLink -> Plan.Load(
            command.url,
            command.label ?: parseUri(command.url)?.host?.removePrefix("www.")?.removePrefix("m.") ?: command.url,
            LoadKind.LINK,
            autoplay = isYouTubeVideoUrl(command.url)
        )
    }

    private fun playerPlan(action: PlayerAction, currentUrl: String?, playerOwned: Boolean): Plan {
        val open = if (playerOwned) null else mediaSectionOf(currentUrl)
        return if (open != null) Plan.Media(open, action = action) else Plan.Player(action)
    }

    // "metti la radio" = l'ultima ascoltata; sulle pagine di CarWeb Media "metti …" cerca lì; "metti radio deejay" da
    // un'altra parte prova la radio e, se non c'è una stazione così ("radio ga ga"), torna a YouTube
    private fun playPlan(query: String, currentUrl: String?): Plan {
        sectionNamed(query)?.let { return Plan.Media(it, play = true) }
        mediaSectionOf(currentUrl)?.let { return Plan.Media(it, query, play = true) }
        val youTube = youTubePlayPlan(query, currentUrl)
        if (isYouTube(currentUrl)) return youTube
        return impliedSection(query)?.let { Plan.Media(it, query, play = true, fallback = Command.YouTubePlay(query)) } ?: youTube
    }

    // "guarda rai 1": prima la TV; se non c'è un canale così è un video
    private fun watchPlan(query: String, currentUrl: String?): Plan {
        sectionNamed(query)?.let { return Plan.Media(it, play = true) }
        mediaSectionOf(currentUrl)?.let { return Plan.Media(it, query, play = true) }
        if (isYouTube(currentUrl)) return youTubePlayPlan(query, currentUrl)
        return Plan.Media(MediaSection.TV, query, play = true, fallback = Command.YouTubePlay(query))
    }

    private fun youTubePlayPlan(query: String, currentUrl: String?): Plan.Load =
        if (isYouTubeMusic(currentUrl)) {
            Plan.Load(youTubeMusicSearchUrl(query), query, LoadKind.YOUTUBE_MUSIC, playFirst = true)
        } else {
            Plan.Load(youTubeSearchUrl(query), query, LoadKind.YOUTUBE, playFirst = true)
        }

    // Solo un nome: "radio" apre la pagina, "radio deejay" prova la stazione; su una pagina di CarWeb Media è quello
    // che si vuole sentire lì
    private fun unmatchedPlan(text: String, currentUrl: String?, siteSearchUrl: (String) -> String): Plan {
        sectionNamed(text)?.let { return Plan.Media(it) }
        mediaSectionOf(currentUrl)?.let { return Plan.Media(it, text, play = true) }
        val search = searchPlan(siteSearchUrl(text), text)
        if (isYouTube(currentUrl)) return search
        return impliedSection(text)?.let { Plan.Media(it, text, play = true, fallback = Command.WebSearch(text)) } ?: search
    }

    /**
     * Ricerca su un sito: con la ricerca del sito se la conosciamo (anche per un preferito o un indirizzo di quel
     * sito, es. amazon.it), altrimenti col motore di ricerca limitato al sito ("site:"). null = non è un sito.
     */
    private fun sitePlan(command: Command.SiteSearch, favorites: List<FavoriteSite>, webSearchUrl: (String) -> String): Plan.Load? {
        // "su Google", "su internet": la ricerca normale col motore scelto
        if (command.site in WEB_NAMES) return Plan.Load(webSearchUrl(command.query), command.query, LoadKind.SEARCH)
        KNOWN_SITES.firstOrNull { command.site in it.names }?.let { site ->
            val url = site.searchUrl(null, command.query)
            // Su Spotify anche «cerca» fa partire il primo brano se somiglia abbastanza (come «metti»): lì si cerca quasi sempre per ascoltare
            return Plan.Load(url, command.query, LoadKind.SITE, siteName = site.label, spotifyPlay = needsSearchFill(url))
        }
        val favorite = findFavorite(command.site, favorites)
        val address = favorite?.url ?: addressOf(command.site)
        val host = address?.let { parseUri(it)?.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") }
            ?: return null
        val url = KNOWN_SITES.firstOrNull { it.matchesHost(host) }?.searchUrl(host, command.query)
            ?: webSearchUrl("${command.query} site:$host")
        return Plan.Load(url, command.query, LoadKind.SITE, siteName = favorite?.name ?: host, spotifyPlay = needsSearchFill(url))
    }

    private fun searchPlan(url: String, label: String): Plan.Load {
        val kind = when {
            isYouTubeMusic(url) -> LoadKind.YOUTUBE_MUSIC
            isYouTube(url) -> LoadKind.YOUTUBE
            else -> LoadKind.SEARCH
        }
        return Plan.Load(url, label, kind)
    }

    /** Ricerca della Main: su YouTube e YouTube Music resta lì, altrove il motore di ricerca. */
    fun defaultSiteSearchUrl(currentUrl: String?, query: String, webSearchUrl: (String) -> String): String = when {
        isYouTubeMusic(currentUrl) -> youTubeMusicSearchUrl(query)
        isYouTube(currentUrl) -> youTubeSearchUrl(query)
        else -> webSearchUrl(query)
    }

    // ------------------------------------------------------------------
    // Pagine di CarWeb Media
    // ------------------------------------------------------------------

    private const val PLAYER_HOST = "player.local"

    // Come si chiamano nelle varie lingue, con o senza articolo. Lingue in ordine: it, en, es, fr, de, pt, ru, hu, ar, hi, zh
    private val SECTION_NAMES: Map<String, MediaSection> by lazy {
        buildMap {
            fun add(section: MediaSection, vararg names: String) = names.forEach { put(foldChars(it), section) }
            add(
                MediaSection.RADIO,
                "radio", "la radio", "le radio", "the radio", "das radio", "o rádio", "a rádio", "rádio", "rádió",
                "a rádió", "rádiót", "a rádiót", "радио", "راديو", "الراديو", "रेडियो", "收音机", "电台", "广播"
            )
            add(
                MediaSection.TV,
                "tv", "la tv", "televisione", "la televisione", "iptv", "la iptv",
                "the tv", "television", "the television",
                "tele", "la tele", "televisión", "la televisión",
                "télé", "la télé", "télévision", "la télévision",
                "fernsehen", "das fernsehen", "fernseher", "den fernseher",
                "a tv", "televisão", "a televisão",
                "тв", "телевизор", "телевидение",
                "tévé", "a tévé", "tévét", "a tévét", "televízió", "a televízió",
                "تلفزيون", "التلفزيون", "التلفاز", "टीवी", "电视"
            )
            add(
                MediaSection.MEDIA,
                "media", "carweb media", "lettore", "il lettore", "la mia musica", "i miei file",
                "player", "the player", "my music", "my files",
                "reproductor", "el reproductor", "mi música", "mis archivos",
                "lecteur", "le lecteur", "ma musique", "mes fichiers",
                "meine musik", "meine dateien",
                "reprodutor", "o reprodutor", "minha música", "a minha música", "meus arquivos",
                "плеер", "медиа", "моя музыка", "мою музыку", "мои файлы",
                "média", "a média", "lejátszó", "a lejátszó", "a zeném", "a zenéim", "zenéim", "a fájljaim",
                "المشغل", "الوسائط", "موسيقاي", "ملفاتي",
                "मीडिया", "प्लेयर", "मेरा संगीत", "मेरे गाने", "मेरी फाइलें",
                "媒体", "播放器", "我的音乐", "我的文件"
            )
            add(
                MediaSection.PODCAST,
                "podcast", "il podcast", "i podcast", "i miei podcast",
                "podcasts", "the podcasts", "my podcasts",
                "pódcast", "los podcasts", "los pódcast", "mis podcasts", "mis pódcast",
                "le podcast", "les podcasts", "mes podcasts",
                "die podcasts", "meine podcasts",
                "os podcasts", "os meus podcasts", "meus podcasts",
                "подкаст", "подкасты", "мои подкасты",
                "podcastok", "a podcastok", "a podcastjaim",
                "بودكاست", "البودكاست", "पॉडकास्ट", "播客", "我的播客"
            )
        }
    }

    private val RADIO_WORDS by lazy { setOf("radio", "rádio", "rádió", "радио", "راديو", "रेडियो", "电台").map(::foldChars).toSet() }
    private val PODCAST_WORDS by lazy {
        setOf("podcast", "podcasts", "pódcast", "podcastot", "подкаст", "подкасты", "بودكاست", "البودكاست", "पॉडकास्ट", "播客")
            .map(::foldChars).toSet()
    }
    private val CHANNEL_WORDS by lazy {
        setOf("canale", "channel", "canal", "chaîne", "kanal", "канал", "csatorna", "قناة", "चैनल", "频道").map(::foldChars).toSet()
    }

    private fun sectionNamed(text: String): MediaSection? = SECTION_NAMES[foldChars(text.trim())]

    // Una frase che si capisce da sola: "radio deejay", "virgin radio", "rai radio 1", "canale 5", "muschio selvaggio
    // podcast". Con la parola della radio più
    // avanti è probabile una canzone ("video killed the radio star"): lì si cerca dove si cercherebbe comunque
    private fun impliedSection(text: String): MediaSection? {
        val words = foldChars(text).split(SPACES).filter { it.isNotEmpty() }
        if (words.size < 2) return null
        val radio = words.indexOfFirst { it in RADIO_WORDS }
        return when {
            words.first() in PODCAST_WORDS || words.last() in PODCAST_WORDS -> MediaSection.PODCAST
            radio == 0 || radio == 1 || radio == words.lastIndex -> MediaSection.RADIO
            words.first() in CHANNEL_WORDS -> MediaSection.TV
            else -> null
        }
    }

    /** La pagina di CarWeb Media di un indirizzo; null se è un altro sito. */
    fun mediaSectionOf(url: String?): MediaSection? {
        val uri = parseUri(url) ?: return null
        if (uri.host?.lowercase() != PLAYER_HOST) return null
        val path = uri.path.orEmpty().trimEnd('/')
        // Una foto o un video condivisi, le Altre App e le Impostazioni sono pagine a sé: i comandi vocali non passano da lì
        if (path.startsWith("/shared") || path == "/apps" || path == "/settings") return null
        return when (path) {
            "/tv" -> MediaSection.TV
            "/radio" -> MediaSection.RADIO
            "/podcast" -> MediaSection.PODCAST
            else -> MediaSection.MEDIA
        }
    }

    fun mediaSectionUrl(section: MediaSection): String = when (section) {
        MediaSection.MEDIA -> "https://$PLAYER_HOST/"
        MediaSection.TV -> "https://$PLAYER_HOST/tv"
        MediaSection.RADIO -> "https://$PLAYER_HOST/radio"
        MediaSection.PODCAST -> "https://$PLAYER_HOST/podcast"
    }

    // ------------------------------------------------------------------
    // Siti con la loro ricerca ("cerca … su Amazon")
    // ------------------------------------------------------------------

    /** [names]: come si dice il sito dopo [ALIASES]; [searchUrl] riceve l'host del preferito, se c'è. */
    private class KnownSite(
        val label: String,
        val names: List<String>,
        val matchesHost: (String) -> Boolean,
        val searchUrl: (host: String?, query: String) -> String
    )

    private val KNOWN_SITES = listOf(
        KnownSite("YouTube Music", listOf("youtube music"), { it == "music.youtube.com" }) { _, q -> youTubeMusicSearchUrl(q) },
        KnownSite("YouTube", listOf("youtube"), { it == "youtube.com" || it.endsWith(".youtube.com") }) { _, q ->
            youTubeSearchUrl(q)
        },
        KnownSite("Spotify", listOf("spotify"), { it.endsWith("spotify.com") }) { _, q ->
            "https://open.spotify.com/search/${encode(q)}"
        },
        KnownSite("Amazon", listOf("amazon"), { it.startsWith("amazon.") }) { host, q ->
            "https://www.${host ?: amazonDomain()}/s?k=${encode(q)}"
        },
        KnownSite("eBay", listOf("ebay"), { it.startsWith("ebay.") }) { host, q ->
            "https://www.${host ?: ebayDomain()}/sch/i.html?_nkw=${encode(q)}"
        },
        KnownSite("Wikipedia", listOf("wikipedia"), { it.endsWith("wikipedia.org") }) { host, q ->
            "https://${host ?: wikipediaHost()}/w/index.php?search=${encode(q)}"
        },
        KnownSite("Reddit", listOf("reddit"), { it.endsWith("reddit.com") }) { _, q ->
            "https://www.reddit.com/search/?q=${encode(q)}"
        },
        KnownSite("IMDb", listOf("imdb"), { it.endsWith("imdb.com") }) { _, q -> "https://www.imdb.com/find/?q=${encode(q)}" },
        KnownSite("Twitch", listOf("twitch"), { it.endsWith("twitch.tv") }) { _, q ->
            "https://www.twitch.tv/search?term=${encode(q)}"
        },
        KnownSite("Netflix", listOf("netflix"), { it.endsWith("netflix.com") }) { _, q ->
            "https://www.netflix.com/search?q=${encode(q)}"
        },
        KnownSite(
            "Google Maps",
            listOf("google maps", "maps", "mappe", "mapas", "carte", "karten", "карты", "térkép", "خرائط", "मैप्स", "地图"),
            { false }
        ) { _, q -> "https://www.google.com/maps/search/${encode(q)}" },
        KnownSite("DAZN", listOf("dazn"), { it.endsWith("dazn.com") }) { _, q -> "https://www.dazn.com/search/${encode(q)}" },
        KnownSite("Google News", listOf("google news", "google notizie", "news"), { it == "news.google.com" }) { _, q ->
            "https://news.google.com/search?q=${encode(q)}"
        },
        KnownSite("Booking", listOf("booking", "booking.com"), { it.endsWith("booking.com") }) { _, q ->
            "https://www.booking.com/searchresults.html?ss=${encode(q)}"
        },
        KnownSite("Tripadvisor", listOf("tripadvisor", "trip advisor"), { it.contains("tripadvisor.") }) { host, q ->
            "https://www.${host ?: "tripadvisor.com"}/Search?q=${encode(q)}"
        },
        KnownSite("Subito", listOf("subito", "subito.it"), { it.endsWith("subito.it") }) { _, q ->
            "https://www.subito.it/annunci-italia/vendita/usato/?q=${encode(q)}"
        },
        KnownSite("GitHub", listOf("github", "git hub"), { it.endsWith("github.com") }) { _, q ->
            "https://github.com/search?q=${encode(q)}"
        },
        KnownSite("X", listOf("twitter"), { it == "x.com" || it.endsWith("twitter.com") }) { _, q ->
            "https://x.com/search?q=${encode(q)}"
        },
        KnownSite("Facebook", listOf("facebook"), { it.endsWith("facebook.com") }) { _, q ->
            "https://www.facebook.com/search/top?q=${encode(q)}"
        },
        KnownSite("TikTok", listOf("tiktok", "tik tok"), { it.endsWith("tiktok.com") }) { _, q ->
            "https://www.tiktok.com/search?q=${encode(q)}"
        },
        KnownSite("Pinterest", listOf("pinterest"), { it.contains("pinterest.") }) { _, q ->
            "https://www.pinterest.com/search/pins/?q=${encode(q)}"
        }
    )

    // Nomi che vogliono dire "il web": ricerca col motore scelto, non su un sito
    private val WEB_NAMES = setOf(
        "google", "internet", "web", "il web", "the web", "the internet", "интернете", "интернет", "الانترنت",
        "इंटरनेट", "网上", "网络", "互联网"
    )

    // I nomi lunghi prima: "google maps ristoranti" è Google Maps, non "google"
    private val SITE_NAMES: List<String> by lazy {
        (KNOWN_SITES.flatMap { it.names } + WEB_NAMES).sortedByDescending { it.length }
    }

    /** "amazon cuffie bluetooth" → ("amazon", "cuffie bluetooth"); un sito sconosciuto è la prima parola. */
    private fun splitSiteFirst(text: String): Pair<String, String>? {
        val site = SITE_NAMES.firstOrNull { text.startsWith("$it ") } ?: text.substringBefore(' ')
        val query = text.removePrefix(site).trim()
        return if (site.isEmpty() || query.isEmpty()) null else site to query
    }

    // Amazon ed eBay del paese del telefono, Wikipedia nella sua lingua
    private fun country(): String = Locale.getDefault().country.uppercase(Locale.ROOT)

    private fun amazonDomain(): String = when (country()) {
        "IT" -> "amazon.it"
        "DE", "AT", "CH" -> "amazon.de"
        "FR" -> "amazon.fr"
        "BE" -> "amazon.com.be"
        "ES" -> "amazon.es"
        "GB", "IE" -> "amazon.co.uk"
        "NL" -> "amazon.nl"
        "PL" -> "amazon.pl"
        "SE" -> "amazon.se"
        "TR" -> "amazon.com.tr"
        "IN" -> "amazon.in"
        "JP" -> "amazon.co.jp"
        "BR" -> "amazon.com.br"
        "MX" -> "amazon.com.mx"
        "CA" -> "amazon.ca"
        "AU" -> "amazon.com.au"
        "AE" -> "amazon.ae"
        "SA" -> "amazon.sa"
        "EG" -> "amazon.eg"
        else -> "amazon.com"
    }

    private fun ebayDomain(): String = when (country()) {
        "IT" -> "ebay.it"
        "DE" -> "ebay.de"
        "AT" -> "ebay.at"
        "CH" -> "ebay.ch"
        "FR" -> "ebay.fr"
        "ES" -> "ebay.es"
        "GB" -> "ebay.co.uk"
        "IE" -> "ebay.ie"
        "NL" -> "ebay.nl"
        "PL" -> "ebay.pl"
        "AU" -> "ebay.com.au"
        "CA" -> "ebay.ca"
        else -> "ebay.com"
    }

    private fun wikipediaHost(): String = "${Locale.getDefault().language.ifEmpty { "en" }}.wikipedia.org"

    fun youTubeSearchUrl(query: String) = "https://www.youtube.com/results?search_query=${encode(query)}"

    fun youTubeMusicSearchUrl(query: String) = "https://music.youtube.com/search?q=${encode(query)}"

    /** Indicazioni di Google Maps nel browser, dalla posizione attuale (Main). */
    fun mapsDirectionsUrl(destination: String) =
        "https://www.google.com/maps/dir/?api=1&destination=${encode(destination)}"

    /** Il link che avvia la guida nell'app del telefono: Waze se chiesto, altrimenti Google Maps. */
    fun navigationAppLink(destination: String, waze: Boolean) =
        if (waze) "https://waze.com/ul?q=${encode(destination)}&navigate=yes"
        else mapsDirectionsUrl(destination) + "&travelmode=driving&dir_action=navigate"

    // "… con Waze", "… su Google Maps": l'app chiesta in fondo alla destinazione
    private val NAVIGATION_APP = Regex(
        "\\s+(?:su|con|usando|in|on|with|using|en|sur|avec|auf|mit|no|na|com)\\s+(waze|google\\s+maps|maps)\\s*$",
        RegexOption.IGNORE_CASE
    )

    /** Toglie dalla destinazione l'app chiesta a voce; il secondo valore è vero solo per Waze. */
    fun splitNavigationApp(destination: String): Pair<String, Boolean> {
        val match = NAVIGATION_APP.find(destination) ?: return destination to false
        return destination.substring(0, match.range.first) to match.groupValues[1].equals("waze", ignoreCase = true)
    }

    /**
     * Destinazione per il navigatore di Android Auto (Wide, CarContext.ACTION_NAVIGATE). Spazi come "+", nel
     * formato degli esempi della documentazione di startCarApp ("geo:0,0?q=123+Main+St").
     */
    /**
     * Il testo di una richiesta di navigazione che Android Auto passa alla Wide (CarContext.ACTION_NAVIGATE): `geo:0,0?q=Milano`,
     * `geo:45.4,9.1?q=45.4,9.1(Duomo)` o `google.navigation:q=Milano`. null = solo coordinate, niente da cercare.
     */
    fun destinationFromNavigation(data: String?): String? {
        val text = data?.trim().orEmpty()
        val query = Regex("[?&:]q=([^&]*)").find(text)?.groupValues?.get(1) ?: return null
        val decoded = try { java.net.URLDecoder.decode(query, "UTF-8") } catch (_: Exception) { return null }
        // "45.4,9.1(Duomo)": vale il nome tra parentesi; solo coordinate, niente
        val label = Regex("\\(([^)]+)\\)\\s*$").find(decoded)?.groupValues?.get(1)
        val result = (label ?: decoded).trim()
        return result.takeIf { it.isNotEmpty() && !Regex("[-+0-9., ]+").matches(it) }
    }

    /** La pagina di ricerca di un sito che non legge il testo dall'indirizzo: Spotify. */
    fun needsSearchFill(url: String?): Boolean {
        val uri = parseUri(url) ?: return false
        return uri.host?.lowercase()?.endsWith("spotify.com") == true && uri.path.orEmpty().startsWith("/search")
    }

    fun navigationGeoUri(destination: String) = "geo:0,0?q=${URLEncoder.encode(destination, "UTF-8")}"

    /** Pagina dei risultati di una ricerca di YouTube o YouTube Music (dove parte il primo risultato). */
    fun isSearchResultsPage(url: String?): Boolean {
        val uri = parseUri(url) ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path.orEmpty()
        return when {
            host == "music.youtube.com" -> path.startsWith("/search")
            host == "youtube.com" || host.endsWith(".youtube.com") -> path.startsWith("/results")
            else -> false
        }
    }

    private fun isYouTubeMusic(url: String?): Boolean = parseUri(url)?.host?.lowercase() == "music.youtube.com"

    /** Pagina di YouTube o YouTube Music: lì il video di "metti …" parte anche con l'autoplay spento. */
    fun isYouTubeUrl(url: String?): Boolean = isYouTube(url)

    /** Un video di YouTube o YouTube Music (non la home, una ricerca o un canale). */
    fun isYouTubeVideoUrl(url: String?): Boolean {
        if (!isYouTube(url)) return false
        val uri = parseUri(url) ?: return false
        val path = uri.path.orEmpty()
        return (uri.host.equals("youtu.be", ignoreCase = true) && path.length > 1) ||
                path == "/watch" || listOf("/shorts/", "/live/", "/embed/").any { path.startsWith(it) }
    }

    private fun isYouTube(url: String?): Boolean {
        val host = parseUri(url)?.host?.lowercase() ?: return false
        return host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be"
    }

    private fun parseUri(url: String?): URI? = try {
        url?.let { URI(it) }
    } catch (_: Exception) {
        null
    }

    // %20 e non "+" per gli spazi: va bene sia nelle query sia nei percorsi (Spotify, Maps, DAZN)
    private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

    // ------------------------------------------------------------------
    // Preferiti e indirizzi ("apri …")
    // ------------------------------------------------------------------

    /** Il preferito che si chiama come quello detto (o il cui sito ha quel nome), altrimenti null. */
    fun findFavorite(target: String, favorites: List<FavoriteSite>): FavoriteSite? {
        val key = simplify(target)
        if (key.isEmpty()) return null
        val compact = key.replace(" ", "")
        val named = favorites.map { it to simplify(it.name) }

        // Stesso nome, anche senza spazi ("whats app" = "WhatsApp")
        named.firstOrNull { (_, name) -> name == key || name.replace(" ", "") == compact }?.let { return it.first }
        // Stesso sito ("youtube" = m.youtube.com)
        favorites.firstOrNull { siteName(it.url) == compact }?.let { return it }
        if (compact.length < 3) return null
        // Il nome comincia così o ne contiene la parola ("netflix" = "Netflix Italia"): il più corto
        named.filter { (_, name) -> name.startsWith(key) || name.split(' ').contains(key) }
            .minByOrNull { it.second.length }?.let { return it.first }
        // Una lettera capita male ("netflics")
        if (compact.length >= 5) {
            named.firstOrNull { (_, name) -> editDistance(name.replace(" ", ""), compact) <= 1 }?.let { return it.first }
        }
        return null
    }

    private val DOT_WORDS = Regex("\\s+(punto|dot|point|punkt|ponto|точка|pont|نقطة|डॉट)\\s+")
    private val CHINESE_DOT = Regex("(?<=[a-z0-9])\\s*点\\s*(?=[a-z])")

    /** "repubblica punto it" o "repubblica.it" → indirizzo; null se non lo è. */
    fun addressOf(target: String): String? {
        val candidate = target
            .replace(DOT_WORDS, ".")
            .replace(CHINESE_DOT, ".")
            .replace(Regex("\\s*\\.\\s*"), ".")
            .trim()
        return UrlUtils.asUrlOrNull(candidate)
    }

    // Nome del sito senza "www." e dominio di primo livello: "https://web.whatsapp.com" → "whatsapp"
    private fun siteName(url: String): String? {
        val labels = parseUri(url)?.host?.lowercase()?.split('.')?.filter { it.isNotEmpty() } ?: return null
        return when {
            labels.size >= 2 -> labels[labels.size - 2]
            labels.size == 1 -> labels[0]
            else -> null
        }
    }

    private fun simplify(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^\\p{L}\\p{N}\\p{M}]+"), " ")
            .trim()

    private fun editDistance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }

    // ------------------------------------------------------------------
    // Testo e schemi
    // ------------------------------------------------------------------

    // Minuscole, segni diacritici arabi e varianti di alef, nukta hindi: scritture diverse della stessa parola
    private fun foldChars(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFC).lowercase()
            .replace(ARABIC_MARKS, "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace("़", "")
            .replace('’', '\'')

    private fun normalize(text: String): String {
        var result = foldChars(text)
        for ((regex, replacement) in ALIASES) result = result.replace(regex, replacement)
        return result.replace(EDGE_PUNCTUATION, "").replace(SPACES, " ")
    }

    private fun cleanQuery(query: String): String =
        query.trim().replace(QUOTES, "").replace(EDGE_PUNCTUATION, "").trim()

    private fun compile(kind: Kind, pattern: String): Rule {
        val folded = foldChars(pattern)
        val slots = mutableListOf<String>()
        // Con il sito in fondo ("cerca {q} su {site}") il testo va fino all'ultimo "su": "cerca libri su roma su amazon"
        val queryBeforeSite = folded.indexOf("{q}").let { it >= 0 && it < folded.indexOf("{site}") }
        val regex = StringBuilder()
        val literal = StringBuilder()
        fun flush() {
            if (literal.isNotEmpty()) {
                regex.append(Regex.escape(literal.toString()))
                literal.clear()
            }
        }
        var i = 0
        while (i < folded.length) {
            when {
                folded.startsWith("{q}", i) -> {
                    flush()
                    regex.append(if (queryBeforeSite) "(.+)" else "(.+?)")
                    slots.add("q")
                    i += 3
                }
                folded.startsWith("{site}", i) -> {
                    flush()
                    regex.append("(.+?)")
                    slots.add("site")
                    i += 6
                }
                folded[i] == ' ' -> {
                    flush()
                    regex.append("\\s+")
                    i++
                }
                folded[i] == '~' -> {
                    flush()
                    regex.append("\\s*")
                    i++
                }
                else -> {
                    literal.append(folded[i])
                    i++
                }
            }
        }
        flush()
        return Rule(kind, Regex(regex.toString()), slots, siteBeforeQuery = folded.contains("{site} {q}"))
    }
}
