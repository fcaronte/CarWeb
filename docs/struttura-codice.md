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

Come sono fatte le estensioni: `internal fun WideScreen.nome()` in un file a parte; i membri privati della classe che servono sono diventati `internal`. Per una nuova funzione della Wide mettila nel file del suo argomento.

Lasciati interi di proposito (grandi composable con molto stato condiviso, rischio di rompere senza una prova sul dispositivo): `BrowserScreen` (la `AndroidView` con la WebView e i suoi client), `MainScreen`. Per spezzarli serve prima un oggetto che raccolga lo stato.
