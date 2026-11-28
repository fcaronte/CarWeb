# Struttura del codice dopo il riordino (27/11/2026)

Nessun comportamento cambiato: solo codice spostato in file per argomento (compila, 257 test Kotlin e 97 test JS passano; **non provato su telefono né in auto**).

| Prima | Ora |
|---|---|
| `web/BrowserJavascript.kt` (2458 righe) | `BrowserJavascript` (viewport, ciclo di vita), `PageHooksScripts` (pezzi dello script di avvio pagina), `MediaCommandScripts` (play, pausa, avanti, indietro, seek), `InputScripts` (scrittura nei campi, tasti BT), `FullscreenScripts`, `DesktopSpoofScripts`, `PageGestureScripts`, `SpotifyScripts` |
| `car/WideScreen.kt` (3937 righe) | `WideScreen` (stato, callback dell'host, display e presentazione) più funzioni di estensione per argomento: `WideVoice`, `WideBluetooth`, `WideFullscreen`, `WideDock`, `WideSidebarLayout`, `WideLayout`, `WideNavigation`, `WideSitePrefs`, `WidePageWebView` (la WebView di una pagina) |
| `mediaservice/CarMediaService.kt` | `CarMediaWeather`, `CarMediaNotification`, `CarMediaVoice` |
| `smartphone/VirtualDisplayService.kt` | `VirtualDisplayAudio`, `VirtualDisplayInput` |
| `voice/VoiceCommands.kt` (1440 righe) | `VoicePhrases` (le frasi di tutte le lingue), `VoiceAliases` |
| `pages/SettingsApi.kt` | `SettingsSchemaJson` (lo schema come JSON) |
| `ui/BrowserScreen.kt` (1913 righe) | `BrowserBridge` (l'`AndroidBridge` della scheda), `BrowserChromeClient`, `BrowserWebViewClient` (classi con le dipendenze passate come parametri e piccole funzioni per lo stato del composable), `BrowserTabSetup` (impostazioni, tema e script di avvio della WebView), `BrowserPopupWindow`, `BrowserDictation` |
| `ui/MainScreen.kt` (1275 righe) | `MainVoicePlan` (esecuzione dei comandi vocali sulle schede), `MainStartup` (prima schermata all'avvio), `SiteToggles` (scudo AdBlock e scelta desktop/mobile) |
| `pages/LocalPlayer.kt` | `RangeSupport` (range dei file serviti, con test) |

Come sono fatte le estensioni: `internal fun WideScreen.nome()` in un file a parte; i membri privati della classe che servono sono diventati `internal`. Per una nuova funzione della Wide mettila nel file del suo argomento.

Lasciati interi di proposito (grandi composable con molto stato condiviso, rischio di rompere senza una prova sul dispositivo): lo stato e gli effetti di `BrowserScreen`, e `MainScreen` (la parte `when (currentScreen)` con i rami Browser, Dashboard, Impostazioni e schede). Per spezzarli serve prima un oggetto che raccolga lo stato.

Quando si sposta un pezzo di un composable in una classe: lo stato letto con `by` va passato come funzione (`{ stato }`), mai come valore, altrimenti si legge il valore del momento della creazione; dentro le stringhe `$funzione()` non si chiama, serve `${funzione()}`.
