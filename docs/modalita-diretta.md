# Modalità diretta (progetto, 26/11/2026)

## Stato (26/11/2026, sera): scritto e compilato, NIENTE provato su un telefono né con un'autoradio

| Tappa | Stato |
|---|---|
| M0 modulo `aap/` da AARE | fatto, 222 test del protocollo passano (`./gradlew :aap:test`) |
| M1 video + tocchi su un'autoradio di prova | scritto (`direct/`: `DirectModeService`, `DirectSession`, `DirectVideo`, `DirectProjection`, `DirectTouch`), non provato |
| M2 la Main nella proiezione, stato di guida dai sensori | scritto (`ComposeView` in una `Presentation`, `DirectOwner`), non provato |
| M3 USB (AOA), certificati, menu | scritto: `DirectUsbActivity`, `UsbAccessoryTransport`, `DirectCertificate` (importa, scarica con controllo della CA di Google, rinnovo automatico opzionale, scadenza), menu nelle Impostazioni, disattiva/riattiva Android Auto con Shizuku (`DirectAndroidAuto`); il controllo del certificato ha i suoi test |
| M4 audio con Shizuku | scritto (`DirectAudio`, `VirtualDisplayService.startAudioCapture`: politica audio per riflessione), non provato; tasti del volante inoltrati alla Main e al lettore; microfono dell'auto non usato |
| M5 wireless | **portato da AARE, non provato** (`direct/wireless/`: `WirelessConnector` Bluetooth RFCOMM + avvio, `HeadUnitNetwork` rete Wi-Fi dell'autoradio, `HandshakeChoice`; `DirectBluetoothReceiver` parte quando si collega l'autoradio scelta; menu: scelta dell'autoradio accoppiata, compatibilità (automatica / integrata / adattatore), permessi, «Collega ora»). Non portato: l'associazione del dispositivo («companion device»), l'approvazione del Wi-Fi con Shizuku e il ripristino automatico dopo una caduta del collegamento (3 tentativi e basta) |
| M6 pagine telefono e messaggi | **non fatto**, dopo che la modalità funziona in un'auto |

### Come provarla sul PC (M1-M2)

1. Impostazioni > Modalità diretta: accendi la modalità e il server di sviluppo (e, per separare i problemi, la pagina di prova).
2. Dal computer: `adb forward tcp:5277 localabstract:carweb_hu`.
3. Avvia un'autoradio da scrivania e collegala a `localhost:5277` (il Desktop Head Unit di Google, o l'Open Head Unit).
4. Cerca nel registro (`adb logcat | grep -E "DirectMode|DirectSession|DirectVideo|DirectProjection|AapProtocol"`): righe `video config`, `video focus: projected`, `encoder …`, `display … shown`.
5. Se l'immagine non arriva, mandare il registro: dice dove si ferma (versione, configurazione video, codificatore, display).

### Cosa potrebbe non andare (da leggere nel registro)

- `createVirtualDisplay returned null` / la `Presentation` non si mostra: i flag del display o il tipo di finestra.
- Nessun fotogramma: il codificatore non parte con il profilo Baseline o la superficie.
- Tocchi nel posto sbagliato: la mappa dal pannello dell'autoradio al display (`DirectTouch`).
- Audio assente: Shizuku non pronto o il sistema rifiuta la politica audio (riga `startAudioCapture … refused`).

CarWeb prende il posto di Android Auto sul telefono: parla il protocollo di Android Auto (AAP) con l'autoradio, le manda
la sua interfaccia come video H.264 e riceve i tocchi veri. Opzionale, spenta di serie, con un menu tutto suo nelle
Impostazioni. Ispirata a [AARE](https://github.com/prototux/AARE) (GPL-3.0-or-later), come ha fatto Xtreme Player.

## Decisioni già prese con l'utente

- **Licenza GPL-3.0-or-later** (dalla prima release dopo la 2.9): permette di riusare il codice di AARE. Le versioni fino alla
  2.9 restano MIT.
- **Si parte dalla Main così com'è** (schede, dock, schermo diviso, app Shizuku): in questa modalità l'auto mostra la Main,
  non la Wide. La Wide e la Main dentro Android Auto restano come sono: la modalità diretta è un terzo ingresso. Una shell
  nuova pensata per l'auto si valuta dopo.
- **Il player audio di Android Auto non c'è** in questa modalità (la scheda del player è di Google): se ne riparla dopo.
- **Certificati:** importa da file, scarico da una fonte pubblica dichiarata e rinnovo automatico (opzionale, con la data di
  scadenza e l'avviso due settimane prima). Nessuna chiave dentro l'APK. Solo fuori dal Play Store (GitHub).
- **Collegamento ad Android Auto:** la scheda di sistema dell'app (apri di default / disattiva). Via cavo Android chiede quale
  app usa l'accessorio USB: con «Sempre» sceglie CarWeb. L'app non può scegliere per l'utente.

## Cosa si riusa di AARE (e come)

AARE ha il protocollo in un modulo a parte, `aap/` (Kotlin puro JVM, circa 200 KB in 19 file, con i test): framing, TLS 1.2
(il telefono è il server), versione, scoperta dei servizi, canali (video, audio, input, sensori…), avvio wireless
(Bluetooth + Wi-Fi) e due simulatori: `runPhoneSim` (un «telefono» da scrivania che manda un file H.264 sulla porta TCP 5277)
e `runHeadUnit`. Le definizioni dei messaggi (`aap/src/main/proto/`) vengono da aasdk, GPL-3.0-or-later.

Piano: **copiare il modulo `aap/` in CarWeb** (cartella `aap/`), fissando il commit di AARE di partenza (oggi
`04030d190b28b90d130eeb1f62296289e3654ca1`, 25/11/2026), tenendo intestazioni, `NOTICE.md` e crediti, e segnando le
modifiche. Servono nel catalogo versioni il plugin protobuf, `protobuf-javalite` e `kotlinx-coroutines` (come AARE: tutto in
`gradle/libs.versions.toml`). Il resto (sessione di proiezione, display, tocchi, sensori) lo scriviamo noi sopra la Main:
dal codice di AARE (`app/.../car/`, `transport/`) si prende l'idea, e il codice dove serve, con i crediti.

## Come funziona in CarWeb

1. **Servizio in primo piano** `direct/DirectModeService` (parte quando l'accessorio USB è collegato, o da un tasto):
   tiene la sessione AAP.
2. **Trasporto:** USB accessory (AOA) per primo; Wi-Fi/Bluetooth dopo. Per sviluppare: server TCP 5277 sulla rete locale
   (su Android 17 serve il permesso rete locale) per il DHU o l'Open Head Unit.
3. **Video:** un `VirtualDisplay` creato da noi con la superficie di un `MediaCodec` H.264; sopra ci gira la Main
   (come la Wide: una `Presentation` con le viste, oppure un'attività sul display). Frame chiave su richiesta, controllo
   di flusso con gli ack, bitrate adattivo.
4. **Tocchi:** dai messaggi di input AAP a `MotionEvent` veri (più dita, coordinate), come fa già la Main sul display
   virtuale: spariscono i giri della Wide (pannello attivo, script di scorrimento).
5. **Stato di guida e modalità passeggero:** dai sensori AAP (freno a mano, velocità, marcia). Oggi `DrivingState` legge
   Android Auto: va aggiunta una seconda fonte, e la copertura in movimento deve valere anche qui.
6. **Tastiera:** la tastiera passeggero di CarWeb (la tastiera di Android Auto non c'è).
7. **Audio con Shizuku (scelta dell'utente, 26/11/2026: così si usano anche le app degli altri, non solo la nostra).** Le app
   suonano dagli altoparlanti del telefono: per portare l'audio all'auto va catturato. La shell di Shizuku ha il permesso
   `MODIFY_AUDIO_ROUTING`, quindi dal nostro servizio utente di Shizuku (quello che crea già i display virtuali) si registra
   una **politica audio** (`AudioPolicy` con regole di mixaggio) che prende l'audio di tutte le app: la musica e la voce del
   navigatore possono andare su canali separati dell'auto e l'altoparlante del telefono resta muto. L'audio torna all'app
   dal servizio (tubo o memoria condivisa) e parte sul canale audio AAP. Serve Android 12 o più recente. Se il telefono rifiuta
   la politica, ripiego su un metodo più debole (cattura dello schermo con MediaProjection: niente voce del navigatore su un
   canale suo, e alcune app si possono escludere). Prima versione senza audio (M1-M3), l'audio è M4.
8. **Menu «Modalità diretta»** (nello schema delle Impostazioni, `SettingsSchema` + `SettingsApi`, come ogni opzione):
   interruttore, stato della connessione, scheda certificati (importa, scarica, rinnovo automatico, scadenza), collegamento a
   Android Auto, istruzioni per l'accessorio USB, server di sviluppo. Con Shizuku acceso un tasto (opzionale, con conferma e
   reversibile) per **disattivare Android Auto** (`pm disable-user`, mai disinstallarlo né cancellargli i dati) e per riattivarlo
   (`pm enable`): AARE fa così, e il servizio utente di Shizuku già c'è.

## Pietre miliari

| # | Cosa | Come si verifica |
|---|---|---|
| M0 | Modulo `aap/` dentro CarWeb, compila e passa i suoi test; licenze e crediti a posto | `./gradlew :aap:test` |
| M1 | Una pagina di CarWeb arriva sullo schermo del DHU / Open Head Unit via TCP, con i tocchi | prova sul PC, senza auto e senza certificati di Google |
| M2 | La Main intera (schede, dock, schermo diviso) in M1, tastiera passeggero, copertura in movimento | prova sul PC con sensori finti |
| M3 | USB in un'auto vera, certificati (importa/scarica), una sessione stabile | prova in auto, da fermi |
| M4 | Audio con Shizuku (politica audio, canali musica e navigazione), microfono, tasti del volante | prova in auto |
| M5 | Wireless; rinnovo automatico dei certificati; menu completo e traduzioni (11 lingue) | prova in auto |
| M6 | Pagine telefono e messaggi (notifiche, ruolo app telefono) | dopo M5 |

## Rischi

- **Scadenza del certificato:** secondo le note di AARE il certificato che Google Android Auto presenta ha il leaf in scadenza il
  **31/12/2026** (Google può sostituirlo da remoto). Dopo quella data le autoradio che lo controllano rifiutano quello vecchio:
  per questo il rinnovo automatico è indispensabile, e va provato con un certificato nuovo appena pubblicato.
- **Condizioni di Google / zona grigia:** il certificato è ricavato dall'APK di Android Auto. Solo fuori dal Play Store, mai la
  chiave nel repository o nell'APK, scarico solo se l'utente lo attiva e con un avviso.
- **Compatibilità auto:** ogni auto è un po' diversa (AARE: 59 provate, 25 funzionano, 19 con problemi). Il lavoro lungo è lì.
- **Responsabilità in guida:** il blocco in movimento e la modalità passeggero devono funzionare con la nostra lettura dei sensori.
- **Consumo e calore:** codifica H.264 continua mentre l'auto è collegata.
- **Convivenza con Android Auto:** due app per lo stesso accessorio USB.


## Microfono dell'auto (26/11/2026, scritto, non provato)
`DirectMic` apre il canale microfono dell'autoradio e ne manda il PCM al riconoscimento vocale come `EXTRA_AUDIO_SOURCE` (Android 13+). Usato dalla dettatura dei messaggi e dai comandi vocali (Main e Wide) solo con la modalità diretta accesa; altrimenti microfono del telefono. Da provare in auto: se non si sente nulla, il riconoscitore di Google potrebbe ignorare l'extra.

Tasto microfono del volante (27/11/2026, scritto, non provato): `DirectSession.onKey` manda `KEYCODE_VOICE_ASSIST` e `KEYCODE_SEARCH` a `VoiceCommandRouter.startListening()` (ascolta con il microfono dell'auto). Il codice vero dell'autoradio non si sa: le righe `head unit key <n> down|up` nel registro (primi 60 tasti) lo dicono.

## Prove in auto del 27/11/2026 (Ford SYNC 3.2, Opel, Skoda)
- Funziona: collegamento USB e wireless, video, tocchi, tasto microfono del volante (`KEYCODE_SEARCH` 84), microfono dell'auto (con amplificazione e fine frase decisa dall'app), audio delle app all'autoradio.
- Audio: la politica audio con Shizuku fallisce (`Cannot create AudioRecord`, telefono Samsung); funziona la cattura da `REMOTE_SUBMIX` (come scrcpy, app finta della shell). Il focus audio dell'autoradio si chiede quando c'è suono e si rilascia col silenzio. La voce del navigatore resta nello stesso flusso della musica.
- Telefono che dorme: ferma la Main sull'autoradio. In modalità diretta il telefono si tiene sveglio come per le app sull'auto (`VirtualScreenPower`, schermata di attesa nera).
- Margini: le autoradio possono coprire fasce (barre dei tasti): `DirectSession.insetsOf` le legge da `ui_config` e dai margini del video e la Main si impagina dentro. Non provato sulle auto che le dichiarano.

## Auto ricordate e riconnessione (27/11/2026, scritto e compilato, NON provato in auto)
- `direct/DirectCars`: un'auto accoppiata che offre il servizio wireless di Android Auto si collega da sola alla prima volta (interruttore «Riconosci le auto da sola», acceso) e dopo un collegamento riuscito si ricorda; quella scelta a mano vale sempre. Nelle Impostazioni, «Auto ricordate»: toccare un'auto la dimentica (finisce tra le ignorate e non si riaggiunge da sola finché non la si sceglie a mano).
- `DirectBluetoothReceiver` non guarda più una sola auto: `DirectCars.shouldConnect`. La schermata aperta dalla shell (`DirectConnectActivity`) legge l'auto appena vista (`DirectCars.target`).
- Riconnessione (`DirectModeService.scheduleReconnect`): se una sessione wireless cade senza «Disconnetti», si riprova dopo 10, 20, 40, 60, 60 s, ogni giro con i soliti 3 tentativi; solo se il Bluetooth dell'auto è ancora collegato (auto spenta = si smette, riparte al prossimo collegamento).
