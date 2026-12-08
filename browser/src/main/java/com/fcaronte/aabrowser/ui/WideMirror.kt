package com.fcaronte.aabrowser.ui

import android.util.Log
import android.webkit.WebView
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.WideSync

/**
 * La scheda che la Main apre mentre suona la Wide ne è lo specchio: si allinea (video e punto) quando l'utente la guarda,
 * e quando ci preme play continua da dove la Wide è arrivata. Smette di esserlo quando l'utente ci apre altro o quando
 * l'audio è passato alla Main.
 */
internal object WideMirror {
    private const val TAG = "WideMirror"
    private const val SAME_POINT_MS = 3000L

    private var tabId: String? = null
    private var shownUrl = ""

    // Lo specchio è già stato aperto: se l'utente lo chiude o ci apre altro, non glielo si ripropone
    private var offered = false

    fun link(tab: String?, url: String) {
        tabId = tab?.takeIf { WideSync.canMirror(url) }
        shownUrl = url
        offered = tabId != null
    }

    /** Un nuovo collegamento all'auto. */
    fun reset() {
        tabId = null
        offered = false
    }

    /**
     * La Main già aperta torna davanti mentre suona la Wide: apre lo specchio (nella scheda dello stesso sito, se c'è).
     * Vero se l'ha aperto.
     */
    fun offer(): Boolean {
        if (offered || !MediaSessionManager.wideIsPlaying()) return false
        val wide = MediaSessionManager.wideSnapshot() ?: return false
        if (!WideSync.canMirror(wide.url)) return false
        val target = WideSync.urlAt(wide.url, wide.positionMs / 1000)
        val title = runCatching { java.net.URI(target).host }.getOrNull().orEmpty()
        val old = TabManager.findTabIndexByUrlOrHost(target)
        if (old != -1) {
            // Stesso video: la pagina c'è già, il punto lo allinea lo specchio
            if (!WideSync.sameVideo(TabManager.tabs[old].url, target)) {
                detachResumePoint(TabManager.tabs[old].id)
                TabManager.replaceTabContent(TabManager.tabs[old].id, target, title)
            }
            TabManager.switchTab(old)
        } else {
            TabManager.addTab(url = target, title = title)
        }
        Log.i(TAG, "the Wide is playing: its page opens in the Main")
        link(TabManager.activeTab?.id, target)
        return true
    }

    /** La scheda [tab] è davanti: porta la pagina al video e al punto della Wide, senza farla partire. */
    fun show(tab: String, webView: WebView?, session: MediaSessionManager?) {
        val wide = MediaSessionManager.wideSnapshot() ?: return
        follow(tab, webView, session, wide, play = false)
    }

    /** La scheda [tab] ha preso l'audio dalla Wide ([wide] = dov'era in quel momento): continua da lì. */
    fun takeOver(tab: String, webView: WebView?, session: MediaSessionManager?, wide: MediaSessionManager.Snapshot) {
        follow(tab, webView, session, wide, play = true)
        // L'audio è passato alla Main: quando la Wide tornerà a suonare lo specchio si potrà riaprire
        if (tab == tabId) reset()
    }

    private fun follow(
        tab: String,
        webView: WebView?,
        session: MediaSessionManager?,
        wide: MediaSessionManager.Snapshot,
        play: Boolean,
    ) {
        if (tab != tabId) return
        val view = webView ?: return
        val page = view.url ?: return
        // L'utente ci ha aperto altro (resta la sua scelta), o la pagina dello specchio non è ancora arrivata
        if (!WideSync.sameVideo(page, shownUrl)) return
        if (!WideSync.canMirror(wide.url)) return
        if (WideSync.sameVideo(page, wide.url)) {
            // Diretta o pagina senza posizione: è già al punto
            if (wide.positionMs > SAME_POINT_MS) session?.onSeekTo?.invoke(wide.positionMs)
            return
        }
        Log.i(TAG, "the Wide moved to another video: the Main follows (play=$play)")
        val target = WideSync.urlAt(wide.url, wide.positionMs / 1000)
        shownUrl = target
        if (play) {
            view.settings.mediaPlaybackRequiresUserGesture = false
            VoiceCommandRouter.requestAutoplay(VoiceCommandRouter.Target.MAIN)
            VoiceCommandRouter.requestResume(VoiceCommandRouter.Target.MAIN, target)
        }
        view.loadUrl(target)
    }
}
