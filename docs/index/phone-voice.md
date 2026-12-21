# Telefono, messaggi, chiamate, voce

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

## Pagina "Telefono e messaggi"
- `phone/PhoneApi.kt` → `assets/player/phone.html|js|css|svg` — conversazioni, lettura a voce, risposta.
- `phone/MessageListener.kt` — legge le notifiche (serve il permesso "accesso alle notifiche"); niente su disco,
  niente fuori dal telefono.
- `phone/NavCard.kt` — la scheda con la prossima svolta di Google Maps (dalla notifica fissa: distanza nel titolo, via nel testo, freccia nell'icona; Waze non la dà): `parseMeters`, `shouldShow` (impostazione `nav_card`: auto/off/near/always), test in `NavCardTest`; disegnata da `ui/CallOverlay.kt` `NavCardOverlay` (Main, in alto a sinistra) e da `car/WideOverlays.kt` `buildNavCard` (Wide).
- `phone/PhoneMessagesGate.kt` — collega (`requestRebind`) e scollega (`requestUnbind`, dopo 5 minuti) `MessageListener`
  seguendo `CarConnection` (Android Auto classico) e `direct/DirectState.active` (modalità diretta); il componente non si
  disabilita mai (Android toglierebbe il permesso). La decisione è in `phone/ListenerPolicy.kt` (con test).
- `utils/BackgroundReport.kt` — diagnosi del consumo in background: righe `Background` nel registro ogni 15 minuti.
- `utils/LogRecorder.kt` — copia di CarWeb del `logcat` (senza il rumore di sistema, a rotazione) che finisce nel registro condiviso; `utils/DiagnosticLog.kt` è la parte permanente.
- `utils/PhotoDecoder.kt` — foto scelte dall'utente raddrizzate e ridotte (anche su Android 8, senza ImageDecoder).
- `utils/BackgroundRest.kt`, `utils/RestPolicy.kt`, `web/RestableWebView.kt` — pagine a riposo quando CarWeb non serve.
- `phone/MessageStore.kt` — conversazioni in memoria (mai su disco), sincronizzato (più thread).
- `phone/CarAlerts.kt` — avvisi di messaggi e chiamate con Android Auto (opzione): quali mostrare (`CarAlertRules`, con
  test), suono, avviso della Wide; sulla Main sono gli overlay di `ui/CallOverlay.kt`.
- `phone/CarMessageNotification.kt` — il messaggio ripubblicato come notifica che Android Auto legge (con il suo
  `CarMessageReceiver` per rispondi / segna come letto).
- `phone/MessageSpeaker.kt` — legge a voce (voce "da navigatore": `phone/SpeechDucking.kt` abbassa la musica).
- `phone/PhoneVoice.kt` — comandi vocali del telefono (rispondi/rifiuta/chiama/leggi/rispondi ai messaggi),
  conferma vocale "Confermo"/"Annulla" (non più "Sì"/"No", nelle 11 lingue dal 30/11/2026).
- `phone/PhoneCalls.kt` — stato chiamata, rispondi/rifiuta/chiudi/chiama (mai l'app Telefono di sistema: la UI
  della chiamata e l'audio restano al telefono/Bluetooth auto). `ui/CallOverlay.kt` — overlay sullo schermo auto.
- `phone/PhoneFavorites.kt` — contatti preferiti (stella), solo su questo telefono, fuori dal backup.
- `phone/Dictation.kt` — dettatura per le risposte (riconoscimento vocale nativo, non nella WebView).
- `phone/VoiceNotePlayer.kt` — vocali WhatsApp (file letto via Shizuku, `ShizukuAppBridge.openVoiceNote`).

## Comandi vocali (generali, non solo telefono)
- `voice/VoiceCommandRouter.kt` — smista comandi che non vengono dal tasto microfono di una schermata (Assistente/
  Gemini, link condivisi, prova adb debug): il car screen registrato ha sempre priorità sul telefono.
- `voice/VoiceCommands.kt` / `voice/VoicePhrases.kt` (frasi per le 11 lingue) / `voice/VoiceAliases.kt` (altre
  grafie, es. riconoscimento vocale).
- `voice/VoiceApps.kt` / `voice/VoiceExtras.kt` — «apri <app>» e «chiedi a <app> …» (app del telefono con Shizuku; la domanda va all'app con `ShizukuAppBridge.askApp`) e i comandi che CarWeb fa da solo (volume, ora, meteo a voce); eseguiti da `ui/MainVoicePlan.kt` e `car/WideVoice.kt`.
- `ui/VoiceCommandInput.kt` — microfono della Main (barra schede/menu).
- `ui/MainVoicePlan.kt` — esecuzione sulle schede (vedi `docs/index/main-browser.md`).
- `player/MediaVoice.kt` / `player/MediaMatcher.kt` — comandi verso CarWeb Media.
- `direct/DirectMic.kt` — microfono dell'autoradio in modalità diretta (invece del microfono del telefono).

## Regola da non rompere
I comandi vocali in auto hanno sempre priorità sul telefono (`VoiceCommandRouter` con `inCar`); link condivisi
`carOnly` non vanno mai al telefono.
- `voice/ResumeForget.kt` — quando una pausa fa davvero dimenticare il punto della ripresa automatica (dopo 8 s, non se se ne va l'auto).
