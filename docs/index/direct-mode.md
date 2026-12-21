# Modalità diretta (AAP: CarWeb come "head unit" del telefono)

Origine del protocollo e aggiornamenti di AARE: `docs/aare-upstream.md` (leggerlo prima di toccare `aap/` o `direct/wireless/`).
Storico e tappe: `docs/modalita-diretta.md` (leggerlo prima di un lavoro grosso in quest'area). Qui solo "dove sta
il codice". Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/direct/` salvo indicazione diversa.

## Protocollo puro (modulo a parte, nessuna dipendenza Android)
`aap/src/main/kotlin/net/prototux/aare/aap/` (da AARE, GPL-3.0-or-later):
- `AapSession.kt` — la sessione del protocollo (handshake, canali, messaggi).
- `Cryptor.kt`, `cert/SelfSignedCertificate.kt`, `PinStore.kt`, `CertificateRefusal.kt` — TLS e certificati.
- `Frame.kt`, `FrameIo.kt`, `MessageIds.kt` — framing dei messaggi.
- `Transport.kt` — interfaccia di trasporto (USB, socket locale, Bluetooth/Wi-Fi).
- `channels/` — canali video/audio/input/sensori (`CarChannels`, `MediaChannels`, `PhoneChannels`, `SensorRequests`,
  `StartMediaOptions`, `UiConfigUpdate`).
- `wireless/` — `WirelessBootstrap`, `Wpp`, `SdpThrottle` (avvio Bluetooth+Wi-Fi).
- Test e simulatori (`aap/src/test/kotlin/.../sim/`): `HeadUnitSimulator.kt` implementa già per intero il ruolo
  "autoradio" del protocollo — punto di partenza per qualunque lavoro dove CarWeb deve PARLARE come un'autoradio
  (vedi il punto 7 della lista del 04/12/2026, "Android Auto nativo dentro CarWeb"). `PhoneSim.kt`, `HeadUnitClient.kt`.

## Lato CarWeb (sopra il protocollo)
- `DirectModeService.kt` — servizio in primo piano, tiene la sessione AAP; server di sviluppo TCP 5277.
- `DirectSession.kt` — una connessione con un'autoradio: collega video (`DirectVideo`), display (`DirectProjection`),
  tocchi (`DirectTouch`). `end()` chiama `projection.release()` SEMPRE (anche per una caduta che si riconnette da
  sola): vedi `docs/index/virtual-apps-shizuku.md` per l'effetto che questo ha sulle app in schermo diviso.
- `DirectState.kt` — `active: MutableState<Boolean>`, indirizzo auto connessa, `endedAt`/`endedRecently()`.
- `DirectProjection.kt` / `DirectOwner.kt` — display virtuale + `Presentation` che ospita `MainScreen` in modalità
  diretta (NON `MainCarActivity`: qui Compose vive in una `Presentation` con un `LifecycleOwner` fatto a mano).
- `DirectFrames.kt` — ricompositore di quella finestra con un orologio di riserva: a telefono spento alcuni sistemi
  fermano le animazioni e l'interfaccia sull'auto restava ferma (12/12/2026).
- `DirectVideo.kt` — codificatore H.264 Annex-B (CarWeb ha solo un ENCODER: nessun decoder video in arrivo).
- `DirectTouch.kt` — dai tocchi dell'autoradio (coordinate del suo pannello) ai `MotionEvent` veri; gestisce pannelli
  dichiarati in modo sbagliato (`panelUnreliable`, correzione del 04/12/2026).
- `DirectMic.kt` — microfono dell'autoradio per il riconoscimento vocale e, con `startRelay`, per Gemini dentro la scheda Android Auto (`HeadUnitMic`).
- `DirectAudio.kt` / `ProjectionAudio.kt` — audio verso l'autoradio, con Shizuku o con `MediaProjection`.
- `DirectCars.kt` / `DirectBluetoothReceiver.kt` / `DirectConnectActivity.kt` — auto ricordate, riconnessione
  automatica, DPI per auto.
- `DirectCertificate.kt` — certificato che il telefono presenta (import/scarica/rinnovo). `ensureDownloaded`: scaricato da solo accendendo la modalità diretta (anche nella release). Scarica/importa/elimina stanno solo in «Avanzate e prove».
- `DirectAndroidAuto.kt` — disattiva/riattiva Android Auto con Shizuku (convivenza stesso accessorio USB); `lend`/`takeBack` la riattivano solo per la durata della sessione se serve dentro CarWeb.
- `UsbAccessoryTransport.kt`, `LocalSocketTransport.kt`, `wireless/HeadUnitNetwork.kt`,
  `wireless/WirelessConnector.kt`, `wireless/HandshakeChoice.kt` — i trasporti.
- `DirectCluster.kt` — canale video `DISPLAY_TYPE_CLUSTER` (quadro strumenti) con un encoder suo; parte solo se `cockpit/CockpitSource` ha un url. `DirectSession.mainVideoService()` sceglie lo schermo principale tra i servizi video; gli altri non lo toccano (prototipo "invia al cockpit", 06/12/2026, vedi `PROJECT_MEMORY.md`).
- Android Auto dentro CarWeb (CarWeb fa da autoradio): vedi la sezione in fondo.
- `CarStats.kt` / `DirectStats.kt` — statistiche di sistema/sessione nel registro.
- `DirectDelay.kt` — ritardo per la sincronia audio/video.

## Impostazioni di quest'area
Schema in `pages/SettingsSchema.kt` (sezione modalità diretta), letto/scritto da `pages/SettingsApi.kt`.

## Android Auto dentro CarWeb (punto 7; anche nella release dal 12/12/2026, spento di serie)
CarWeb si presenta come AUTORADIO al server «head unit» di Android Auto vero (127.0.0.1:5277, impostazioni
sviluppatore di AA; va acceso a mano prima di ogni collegamento e Shizuku non può avviarlo: servizio non esportato; il
«Server di sviluppo» di CarWeb usa la stessa porta solo con l'opzione `direct_dev_loopback`). Non serve Shizuku. Registro `HeadUnitSession`.
**Si accende** con l'interruttore `headunit_enabled` (Impostazioni > Modalità diretta) dopo un avviso da accettare (scarica certificato e
chiave di un'autoradio di un costruttore, repository di terzi): senza, non esistono tessera, scheda, avvio a schermo intero né scelte.
- `direct/OwnHeadUnit.kt` — Android Auto collegato a CarWeb stessa non è un'auto: `CarMediaService`, `ResumeGate` e `ResumeForget` ignorano quel collegamento. La musica che si ferma al collegamento è ripresa da `keepPlayingThrough` (`mediaservice/CarMediaResumeGuard.kt`).
- `direct/HeadUnitSession.kt` — la sessione: TLS da client, elenco dei servizi (video, input, sensori, 3 audio e microfono: senza audio AA
  chiude subito), identità «Google / Desktop Head Unit» (fissa: con «CarWeb» AA non mostrava le app di origini sconosciute), stato di
  guida (libero da fermi, con stato sconosciuto o con la Modalità passeggero; in movimento 2|8|16), video ricevuto e tocchi mandati.
- `direct/HeadUnitAudio.kt` — l'audio ricevuto, su un uso che AA non cattura (sveglia/accessibilità, scelta `headunit_audio`); mai focus audio.
- `smartphone/VirtualDisplayHeadUnit.kt` (+ `headUnitServer` nell'AIDL, `ShizukuAppBridge.setHeadUnitServer`) — con Shizuku accende il server
  di Android Auto aprendo le sue impostazioni su un display virtuale invisibile e toccando la terza voce del menu a tre puntini (per posizione,
  non per testo); lo spegne con lo stesso tocco; alla chiusura della scheda lo spegne se l'ha acceso CarWeb (`HeadUnitState.startedByUs`). Pulsanti in Impostazioni (gruppo Android Auto) e nella scheda a «server spento».
- Con un collegamento diretto l'audio di Android Auto non suona sul telefono: va ai canali dell'auto (`DirectAudio.relay`, `direct/PcmConvert.kt`).
- `direct/HeadUnitMic.kt` — il microfono chiesto da AA (Gemini): quello dell'auto con la modalità diretta (`DirectMic.startRelay`), altrimenti il telefono.
- `direct/HeadUnitScreen.kt` — risoluzione, margini (forma del riquadro) e DPI dichiarati (test `HeadUnitScreenTest`).
- `direct/HeadUnitVideo.kt` — decoder H.264 sulla superficie. `direct/HeadUnitCertificate.kt` — certificato di un'autoradio vera (scaricato dal repository di aasdk o importato a mano, `importFiles`),
  scaricato da solo dopo il consenso (`ensureDownloaded`), mai nell'APK né nei backup.
- `direct/SoundSources.kt` — il focus audio dell'autoradio è uno per tutti i canali (con test).
- `ui/DirectBtTarget.kt` — trackpad/mouse del telefono sullo schermo diretto (anche Android Auto a schermo intero).
- Riconnessione: `HeadUnitTab` lascia collegare una vista sola (`HeadUnitState.acquire`) e riavvia il server muto con Shizuku.
- `ui/HeadUnitTab.kt` — la scheda `app://carweb.androidauto` della Main (anche nello schermo diviso): al cambio di misura l'immagine si
  adatta subito e dopo 0,8 s ci si ricollega UNA volta, mai a metà di un collegamento (due chiusi di fila bloccano AA); messaggi su
  fondo nero (Riprova, Chiudi). Schermo intero: con la modalità diretta e `headunit_autostart` lo schermo
  dell'auto mostra solo `HeadUnitKiosk` (scelto in `direct/DirectProjection`, non nella Main: la CarWeb dentro Android Auto resta
  quella normale) e si esce con «Esci» di Android Auto.
- Tessera in home: `ui/FavoriteCard.AndroidAutoCard` (nome «Android Auto», icona letta dall'app Android Auto installata: `HeadUnitState.icon`).
- Il percorso Shizuku (Altre App) resta com'è: questo è in più (utente, 04/12/2026).

- `ui/KnobPointer.kt` e `input/CarPad.kt` — manopola e touchpad dell'auto (senza schermo tattile): puntatore sulla Main; registro `DirectInput`. In Android Auto `ui/CarKnobFrame.kt` (registro `CarKnob`).

- `direct/AutoScreenShare.kt`: consenso automatico alla condivisione dello schermo senza Shizuku (appops PROJECT_MEDIA e SYSTEM_ALERT_WINDOW).
- `direct/ConnectTileService.kt`: riquadro «Collega auto» nei pannelli rapidi (apre `DirectConnectActivity`).
- `TrackpadTileService.kt`: riquadro «Trackpad» nei pannelli rapidi (apre `BtInputActivity`).
