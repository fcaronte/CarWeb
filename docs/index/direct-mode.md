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
- Android Auto dentro CarWeb (CarWeb fa da autoradio): vedi la sezione in fondo.
- `CarStats.kt` / `DirectStats.kt` — statistiche di sistema/sessione nel registro.
- `DirectDelay.kt` — ritardo per la sincronia audio/video.

## Impostazioni di quest'area
Schema in `pages/SettingsSchema.kt` (sezione modalità diretta), letto/scritto da `pages/SettingsApi.kt`.

## Android Auto dentro CarWeb (punto 7; solo build di prova, 11/12/2026)
CarWeb si presenta come AUTORADIO al server «head unit» di Android Auto vero (127.0.0.1:5277, impostazioni
sviluppatore di AA; va spento e riacceso prima di ogni collegamento; il «Server di sviluppo» di CarWeb usa la
stessa porta). Registro `HeadUnitSession`.
- `direct/HeadUnitSession.kt` — la sessione: TLS da client, elenco dei servizi (video, input, sensori, 3 audio e
  microfono: senza audio AA chiude subito), video ricevuto e tocchi mandati.
- `direct/HeadUnitAudio.kt` — l'audio ricevuto, su un uso che AA non cattura (sveglia/accessibilità).
- `direct/HeadUnitScreen.kt` — risoluzione, margini (forma del riquadro) e DPI dichiarati (test `HeadUnitScreenTest`).
- `direct/HeadUnitVideo.kt` — decoder H.264 sulla superficie. `direct/HeadUnitCertificate.kt` — certificato di
  un'autoradio vera, scaricato su richiesta, mai nell'APK.
- `ui/HeadUnitTab.kt` — la scheda `app://carweb.androidauto` della Main (anche nello schermo diviso); si ricollega quando
  il riquadro cambia misura. Shizuku non può avviare il server (servizio non esportato). Impostazioni: sezione
  `headunit` (solo debug).
- Tessera in home: `ui/FavoriteCard.AndroidAutoCard`. Il server di Android Auto si accende a mano (Shizuku non può: servizio non esportato).
- Il percorso Shizuku (Altre App) resta com'è: questo è in più (utente, 04/12/2026).

- `ui/KnobPointer.kt` e `input/CarPad.kt` — manopola e touchpad dell'auto (senza schermo tattile): puntatore sulla Main; registro `DirectInput`. In Android Auto `ui/CarKnobFrame.kt` (registro `CarKnob`).
