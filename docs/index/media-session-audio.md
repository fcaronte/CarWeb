# Sessione multimediale, player di Android Auto, ripresa automatica, audio

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/mediaservice/` salvo indicazione diversa.
`CarMediaService.kt` era un file unico, spezzato il 27/11/2026 — vedi `docs/struttura-codice.md`.

## Chi controlla il player (una sola WebView alla volta)
- `MediaFocusManager.kt` — decide quale WebView (scheda Main o Wide) controlla il player: vince l'ultima
  riproduzione avviata, le altre sono messe in pausa e sganciate.
- `MediaSessionManager.kt` — collega UNA WebView al player; solo quella pubblica metadati/stato.
- `CarMediaService.kt` — la sessione Android Auto vera: metadati, stato, pulsanti, tasti al volante
  (`onMediaButtonEvent`), `onCarDisconnected()` (fix 04/12/2026: non cancella più una sessione solo in pausa, per
  non far perdere a CarWeb la gara della ripresa automatica di sistema contro un'altra app).
- `CarMediaVoice.kt` — overlay "In ascolto…" sul player durante un comando vocale.
- `CarMediaWeather.kt` — meteo sul player quando non suona niente (solo in auto, mai sul telefono).
- `CarMediaNotification.kt` / `CarMediaNotificationManager.kt` — notifica Android del player (un post per
  `startForeground`, mai `cancel()` da solo: `removeNotification()`).
- `CarMediaButtonReceiver.kt` — tasti multimediali di sistema.

## Ripresa automatica (un'area trasversale: Main, Wide, app Shizuku, Spotify)
- `voice/ResumeGuard.kt` + `mediaservice/CarMediaResumeGuard.kt` — nei 30 s dopo il collegamento ripreme play se un altro
  lettore prende l'audio alla pagina ripresa.
- `voice/ResumeGate.kt` — parte una volta sola per collegamento all'auto, da una sola schermata. Con CarWebWide davanti
  la ripresa è sua (anche del punto della Main): niente finestra nascosta (`CarMediaService.onNewCarConnection`).
- `ui/MainStartup.kt` (prima apertura) / `ui/MainResume.kt` (Main già aperta) / `car/WideResume.kt` (Wide) /
  `smartphone/VirtualAppResume.kt` (app del telefono) / `web/SpotifyResumer.kt` (Spotify) —
  ognuno ricorda cosa suonava e lo fa ripartire, ma solo se l'ultima pausa non era voluta dall'utente.
- `mediaservice/ResumeHost.kt` — ripresa in sottofondo SENZA aprire attività (finestra nascosta su display
  virtuale dell'app stessa): usata quando Android non lascia aprire attività dallo sfondo.

## Audio tra WebView e app esterne
- `smartphone/VirtualAppAudio.kt` / `smartphone/AudioHandoff.kt` — vedi `docs/index/virtual-apps-shizuku.md`.
- `phone/SpeechDucking.kt` — abbassa l'audio (mai pausa) mentre una voce di sistema parla.
- **Regola da non rompere**: mai richiedere un focus audio PERMANENTE dal lato app (eccetto `SpeechDucking`,
  transitorio "may duck"); ogni WebView lo chiede da sola attraverso Chromium quando il suo media parte davvero.
