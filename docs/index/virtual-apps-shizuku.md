# App del telefono sullo schermo virtuale (Shizuku, schermo diviso, mirroring)

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

## Il percorso con Shizuku (display virtuale vero, un'app per display)
- `smartphone/VirtualDisplayService.kt` — servizio che gira nel PROCESSO DI SHIZUKU (uid shell): crea/aggiorna/
  rilascia `VirtualDisplay`, avvia app (`launch`), inietta tocchi/tasti, tastiera, politica audio per riflessione
  (`VirtualDisplayAudio.kt`), nessuna rotazione forzata (`VirtualDisplayInput.kt`). `.daemon(false)` nel binding
  (`smartphone/ShizukuAppBridge.kt`): il servizio shell muore con il processo di CarWeb, non con una disconnessione
  qualunque (vedi più sotto, non serve cambiarlo per la persistenza in schermo diviso).
- `smartphone/ShizukuAppBridge.kt` — lato app: un'unica connessione (`obtain()`) riusata da tutte le sessioni.
- `smartphone/ShizukuManager.kt` — stato di Shizuku (installato/in esecuzione/permesso).
- `smartphone/VirtualAppSession.kt` — UNA app aperta su UN display virtuale (per una scheda della Main o per la
  Wide): `attach`/`detach` (superficie), `close` (chiude per davvero: app + display), fasi (IDLE/STARTING/RUNNING/
  ERROR), controllo "resta tutto nero" (`BlackFrame.kt`).
- `smartphone/VirtualApps.kt` — registro delle sessioni per tabId (`sessions: ConcurrentHashMap`, un `object`
  INDIPENDENTE dalla composizione Compose — sopravvive a un `remember` perso), elenco app installate, icone,
  preferiti (stella), indirizzi `app://pacchetto`.
- `ui/VirtualAppTab.kt` — la scheda della Main che ospita un'app Shizuku (o, senza Shizuku, il mirroring, vedi
  sotto). **Punto chiave per la persistenza (fix del 04/12/2026)**: la sessione si cerca prima in
  `VirtualApps.sessionOf(tabId)` prima di crearne una nuova con `remember`; nel `DisposableEffect`'s `onDispose` la
  sessione si chiude per davvero SOLO se la scheda non è più in `model/TabManager.kt`'s `tabs` (chiusura esplicita
  dell'utente) — se la Presentation della modalità diretta viene ricreata da zero a una riconnessione (vedi
  `docs/index/direct-mode.md`, `DirectSession.end()` → `projection.release()`), la scheda è ancora in `TabManager`
  e la sessione resta viva, pronta a essere ritrovata dalla prossima composizione.
- `smartphone/VirtualAppAudio.kt` / `smartphone/AudioHandoff.kt` — audio tra il browser e l'app aperta (l'app
  prende il focus da sola, CarWeb non lo chiede mai a suo nome; il browser riprende quando l'app smette).
- `smartphone/VirtualAppResume.kt` — ripresa automatica dell'app aperta quando il telefono suonava.
- `smartphone/CarGone.kt` — allo scollegamento dell auto mette subito in pausa la musica e dopo 30 s chiude app e mirroring e libera il telefono, anche se la sessione della Wide resta viva (chiamato da `voice/ResumeGate.kt`).
- `smartphone/VirtualScreenPower.kt` — tiene sveglio il telefono mentre un'app è davanti sull'auto (schermata di
  attesa `StandbyActivity.kt`), con un'attesa di 8 s prima di rilasciare. NON chiude mai sessioni/schede da solo.
- Due app affiancate nella Main: la regola è `VirtualSplit.canPair`, il disegno in `ui/MainScreen.kt` (`pairMode`, `twoApps`).
- `smartphone/VirtualSplit.kt` — misure del pannello dello schermo diviso (puro, senza Android, con test): densità,
  larghezza minima (barra + 240 dp).
- `smartphone/RawTouch.kt` (Main, tocchi veri rifatti puliti) / `smartphone/VirtualTouch.kt` (Wide, gesti
  dell'host ricostruiti) / `smartphone/WideTouchMonitor.kt` + `input/WideTouchProbe.kt` + `pages/TouchTestApi.kt`
  (sonda di debug dei tocchi veri della Wide, solo build debug).
- Lato Wide: `car/WideVirtualApp.kt` (TextureView in una Presentation) — vedi anche `docs/index/wide.md`.
- UI della scheda: `ui/VirtualAppTab.kt` (sidebar, stato, schermo diviso), `ui/FavoriteCard.kt` (stella nella pagina
  Altre App), pagina `pages/AppsApi.kt` + `assets/player/apps.html|js|css` ("Altre App").

## Senza Shizuku: mirroring di tutto lo schermo (fallback, 29/11/2026)
- **Quando si passa al mirroring** (14/12/2026): da solo solo se Shizuku non è installato. Installato ma fermo o senza
  permesso: avviso con «Usa il mirroring» (`ShizukuManager.needsNotice` / `useMirroring`, vale fino al riavvio del processo),
  «Riprova» e apertura automatica quando Shizuku parte. Main: `ShizukuNotice` in `ui/VirtualAppTab.kt`; Wide: `notice` in
  `car/WideVirtualApp.kt` (i tasti li preme `clickNotice`, i tocchi arrivano solo dall'host).
- `smartphone/ScreenMirror.kt` — permessi di sistema (Accessibilità per il tocco, "Modifica impostazioni di
  sistema" per ruota/luminosità); nessuno obbligatorio.
- `smartphone/ScreenMirrorSession.kt` — il mirroring vero (`VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR`, riusa la proiezione
  già concessa, `direct/ProjectionAudio.kt`, nessun nuovo consenso).
- `smartphone/ScreenMirrorService.kt` — tiene viva la condivisione schermo quando non c'è già una sessione diretta.
- `smartphone/ScreenMirrorAccessibilityService.kt` — tocchi veri simulati (tap, `moveFingers` con
  `GestureDescription.StrokeDescription.continueStroke` per trascinamento/pizzico in diretta), Home, Indietro,
  Recenti.
- `smartphone/MirrorTouchTracker.kt` — puro (con test): da fino a 2 dita decide tap/trascinamento e produce i
  segmenti da mandare in diretta.
- `smartphone/ScreenMirrorDimOverlay.kt` — oscuramento automatico senza toccare `Settings.System`.
- UI: `ui/VirtualAppTab.kt`'s `MirrorAppContent` (stessa scheda e barra laterale del percorso Shizuku).

## Impostazioni di quest'area
`settings/SidebarAction.kt` (dock), `settings/AppSettings.kt` (`virtualAppScale*`, `virtualSplitFraction`,
`virtualSplitSide`, `splitStartScope`), `settings/AutoOpenFavorite.kt` (app in schermo diviso all'avvio),
`smartphone/FavoriteAppsManager.kt` (preferiti/stella).
