# Modalità diretta (AAP: CarWeb come "head unit" del telefono)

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
- `DirectVideo.kt` — codificatore H.264 Annex-B (CarWeb ha solo un ENCODER: nessun decoder video in arrivo).
- `DirectTouch.kt` — dai tocchi dell'autoradio (coordinate del suo pannello) ai `MotionEvent` veri; gestisce pannelli
  dichiarati in modo sbagliato (`panelUnreliable`, correzione del 04/12/2026).
- `DirectMic.kt` — microfono dell'autoradio per il riconoscimento vocale.
- `DirectAudio.kt` / `ProjectionAudio.kt` — audio verso l'autoradio, con Shizuku o con `MediaProjection`.
- `DirectCars.kt` / `DirectBluetoothReceiver.kt` / `DirectConnectActivity.kt` — auto ricordate, riconnessione
  automatica, DPI per auto.
- `DirectCertificate.kt` — certificato che il telefono presenta (import/scarica/rinnovo).
- `DirectAndroidAuto.kt` — disattiva/riattiva Android Auto con Shizuku (convivenza stesso accessorio USB).
- `UsbAccessoryTransport.kt`, `LocalSocketTransport.kt`, `wireless/HeadUnitNetwork.kt`,
  `wireless/WirelessConnector.kt`, `wireless/HandshakeChoice.kt` — i trasporti.
- `DirectCluster.kt` — canale video `DISPLAY_TYPE_CLUSTER` (quadro strumenti) con un encoder suo; parte solo se `cockpit/CockpitSource` ha un url. `DirectSession.mainVideoService()` sceglie lo schermo principale tra i servizi video; gli altri non lo toccano (prototipo "invia al cockpit", 06/12/2026, vedi `PROJECT_MEMORY.md`).
- `HeadUnitProbe.kt` — prova sperimentale: CarWeb come CLIENT verso il server di sviluppo di Android Auto vero
  (127.0.0.1:5277), primo passo del punto 7 (Android Auto nativo in finestra).
- `CarStats.kt` / `DirectStats.kt` — statistiche di sistema/sessione nel registro.
- `DirectDelay.kt` — ritardo per la sincronia audio/video.

## Impostazioni di quest'area
Schema in `pages/SettingsSchema.kt` (sezione modalità diretta), letto/scritto da `pages/SettingsApi.kt`.

## Punto 7 (04/12/2026): Android Auto nativo in una finestra di CarWeb
Idea: non ospitare app di terzi noi stessi (bloccato da `HostValidator` lato app bersaglio), ma farsi passare da
AUTORADIO verso Android Auto vero (che le app di terzi già conoscono e si fidano). `HeadUnitProbe.kt` ha già
dimostrato che un'app normale può parlare col server di sviluppo di Android Auto su 127.0.0.1:5277.
Stato (04/12/2026): `HeadUnitProbe.probe()` fa la stretta di mano TLS come client; Android Auto rifiuta il
certificato autofirmato (errore 7), si prova con quello di `DirectCertificate`. Prossimi passi noti (non scritti): rispondere alla SERVICE_DISCOVERY_REQUEST dichiarando i servizi
(video/audio/input, vedi `HeadUnitSimulator.discoveryResponse()` come riferimento), un DECODER video (oggi solo
encoder), tradurre i tocchi in `InputReport` (vedi `HeadUnitSimulator.tap()`), una voce in "Altre App" per aprire
questa sessione. Vincolo dell'utente (04/12/2026): il percorso Shizuku esistente (app come Waze aperte senza che
rilevino Android Auto) deve restare come è, questo è un percorso AGGIUNTIVO.
- `ui/KnobPointer.kt` e `input/CarPad.kt` — manopola e touchpad dell'auto (senza schermo tattile): puntatore sulla Main; registro `DirectInput`. In Android Auto `ui/CarKnobFrame.kt` (registro `CarKnob`).
