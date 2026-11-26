# Modalità diretta (progetto, 26/11/2026)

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
7. **Audio (il pezzo difficile):** l'audio delle pagine esce dagli altoparlanti del telefono. Per portarlo all'auto va catturato
   (AudioPlaybackCapture con MediaProjection su Android 10+, oppure Shizuku) e mandato sul canale audio AAP. Prima versione
   senza audio; l'audio è la seconda pietra miliare.
8. **Menu «Modalità diretta»** (nello schema delle Impostazioni, `SettingsSchema` + `SettingsApi`, come ogni opzione):
   interruttore, stato della connessione, scheda certificati (importa, scarica, rinnovo automatico, scadenza), collegamento a
   Android Auto, istruzioni per l'accessorio USB, server di sviluppo.

## Pietre miliari

| # | Cosa | Come si verifica |
|---|---|---|
| M0 | Modulo `aap/` dentro CarWeb, compila e passa i suoi test; licenze e crediti a posto | `./gradlew :aap:test` |
| M1 | Una pagina di CarWeb arriva sullo schermo del DHU / Open Head Unit via TCP, con i tocchi | prova sul PC, senza auto e senza certificati di Google |
| M2 | La Main intera (schede, dock, schermo diviso) in M1, tastiera passeggero, copertura in movimento | prova sul PC con sensori finti |
| M3 | USB in un'auto vera, certificati (importa/scarica), una sessione stabile | prova in auto, da fermi |
| M4 | Audio (cattura e invio), microfono, tasti del volante | prova in auto |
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
