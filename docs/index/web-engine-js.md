# Motore web e script iniettati (AdBlock, popup, DAZN, Spotify, YouTube, zoom video)

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

## Il ponte comune Main/Wide
- `web/PageBridge.kt` — i ~18 metodi `@JavascriptInterface` comuni (FINALI: non sovrascrivibili, vedi
  `docs/struttura-codice.md`); differenze tra Main e Wide passate come dati/funzioni, mai override.
  `ui/BrowserBridge.kt` (Main) e `car/WidePageWebView.kt` (Wide, oggetto anonimo) lo estendono.

## Script JavaScript iniettati (repository centrale + moduli per argomento)
`web/BrowserJavascript.kt` era 2458 righe, spezzato il 27/11/2026:
- `web/BrowserJavascript.kt` — viewport, ciclo di vita pagina, classe `in-wide`/`--host-end`.
- `web/PageHooksScripts.kt` — pezzi dello script di avvio pagina.
- `web/MediaCommandScripts.kt` — `PLAY_SCRIPT`/`PAUSE_SCRIPT`/`STOP_SCRIPT`/seek (mai testo "Play"/"Pausa" nei
  bottoni della pagina: questi script cliccano per etichetta/classe).
- `web/InputScripts.kt` — scrittura nei campi (`insertText` prima di tutto), tasti Bluetooth.
- `web/FullscreenScripts.kt` — ripristino fullscreen al ritorno dal background.
- `web/DesktopSpoofScripts.kt` — finto user agent desktop.
- `web/PageGestureScripts.kt` — pressione prolungata sui link.
- `web/SpotifyScripts.kt` / `web/SpotifyResumer.kt` / `web/SpotifyTap.kt` — ripartenza Spotify alla ripresa
  automatica (click da script, poi tocco vero se non basta).
- `web/VideoFit.kt` → `assets/scripts/video-fit.js` — Adatta/Riempi/Allunga sui video a schermo intero dei siti.
- `web/SponsorBlock.kt` → `assets/scripts/sponsorblock.js` — salta gli sponsor su YouTube.
- `web/ChatSounds.kt` → `assets/scripts/chat-sounds.js` — suoni dei messaggi muti su WhatsApp Web e Telegram Web.
- `assets/scripts/audio-boost.js` / `player/AudioBoost.kt` — amplificazione audio.

## AdBlock e popup pubblicitari
- `adblock/AdBlockHost.kt` — blocco per lista di host (impronte FNV-1a), risposte 204.
- `adblock/AdBlockLists.kt` — scarico/scelta della lista (HaGeZi/AdGuard/custom), mai nell'APK.
- `adblock/AdBlockJavascript.kt` — script correlati.
- `adblock/PopupGuard.kt` — finestre apribili da script: solo stesso sito, sito del link toccato, o pagine di
  accesso/pagamento; mai verso un host pubblicitario.
- `settings/AdBlockSettings.kt` — scelta della lista nelle Impostazioni.

## Desktop/mobile per sito
`web/DesktopModeSites.kt` — scelta salvata per sito (`siteKey`, senza `www.`/`m.`/`mobile.`/`touch.`), mai
per host esatto.

## Siti con integrazioni dedicate
`web/DaznManager.kt` / `web/DaznProxy.kt` — login proxy DAZN (CORS preflight solo per DAZN).
`web/YouTubeManager.kt` — skip, autoplay, mute iniziale.
`web/ZapprManager.kt` — interazioni touch specifiche di Zappr.
`web/GoogleLoginManager.kt` — intercetta `window.open` per il login Google / popup in generale.
`web/SpotifyManager.kt` — vedi sopra.

## Permessi, certificati, dialog di pagina
`web/SitePermissions.kt`, `web/WebLocation.kt`, `web/SslExceptions.kt`, `web/JsDialogRequest.kt`,
`web/UrlUtils.kt` (validazione indirizzi web), `web/WebViewScriptRouter.kt` (quale script tocca a quale pagina).

- `web/PageScripts.kt` — gli script all'inizio di ogni pagina comuni a Main, Wide e cockpit (`addCommonPageScripts`); quelli di una sola schermata restano in `ui/BrowserTabSetup.kt` e `car/WidePageWebView.kt`.

## Stato recente fullscreen (01/01/2027)

- La `×` dell’overlay resta visibile dopo il timeout degli altri comandi e chiama sia l’API fullscreen della pagina sia un fallback nativo su Main e Wide. Su YouTube il player viene lasciato in stato `user-active` dopo il fullscreen automatico; l’avvio automatico attiva il pulsante fullscreen del player con fallback al contenitore.
