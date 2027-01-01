// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.adblock.AdBlockJavascript
import com.fcaronte.aabrowser.player.YoutubeNative
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Gli script che ogni pagina riceve prima dei suoi, in qualunque schermata stia: scheda della Main, Wide, cockpit. Uno script
 * nuovo per tutte si aggiunge qui; quelli di una sola schermata restano a lei. Chi li usa deve avere il ponte `AndroidBridge`
 * ([PageBridge]). L'AdBlock di YouTube a pagina finita non è qui: lo inietta [WebViewScriptRouter] sui domini di YouTube.
 */
internal fun WebView.addCommonPageScripts(context: Context, wide: Boolean = false) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
    fun add(script: String, origins: Set<String> = setOf("*")) {
        WebViewCompat.addDocumentStartJavaScript(this, script, origins)
    }
    add(BrowserJavascript.getLifecycleAndMetadataScript())
    add(GoogleLoginManager.getGoogleOauthFixScript())
    add(GoogleLoginManager.getPopupInterceptorScript())
    // Prima del player di YouTube: toglie i dati delle pubblicità (riserva: lo script a pagina finita)
    add(AdBlockJavascript.getYouTubeAdPruneScript(), AdBlockJavascript.YOUTUBE_ORIGINS)
    // Previene lo scroll/focus automatico verso la playlist in basso su piccolo schermo
    add(YouTubeManager.getPreventPlaylistScrollScript(), AdBlockJavascript.YOUTUBE_ORIGINS)
    // SponsorBlock: salta sponsor e le altre parti scelte (chiede le categorie al ponte)
    add(SponsorBlock.script(context), AdBlockJavascript.YOUTUBE_ORIGINS)
    add(DaznManager.getAuthProxyScript(), setOf("https://www.dazn.com"))
    // Ultimo campo con il focus: se la pagina glielo toglie, tastiera dell'auto e dettatura scrivono comunque lì
    add(InputScripts.getAutoSaveActiveElementScript())
    // Video dei siti a schermo intero: Adatta, Riempi o Allunga (VideoFit)
    add(VideoFit.script(context))
    // Schermo intero automatico: vale solo per un avvio video dentro un gesto dell'utente.
    // Sempre aggiunto: se vale lo decide la pagina a ogni video (AndroidBridge.autoFullscreenAllowed)
    add(AutoFullscreen.script(context))
    // YouTube (beta): lo schermo intero del sito passa all'ExoPlayer (AndroidBridge.playYoutubeNative)
    add(YoutubeNative.script(context), AdBlockJavascript.YOUTUBE_ORIGINS)
    // Elemento a schermo intero (player di YouTube, video): ci si rientra al ritorno dal background
    add(FullscreenScripts.getFullscreenMemoryScript())
    // WhatsApp Web e Telegram Web: i suoni dei messaggi restano muti (ChatSounds)
    add(ChatSounds.script(context), ChatSounds.ORIGINS)
}
