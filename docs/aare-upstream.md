# AARE: da dove viene il codice della modalità diretta e come tenerlo aggiornato

Per chi lavora sulla modalità diretta (agenti AI compresi). La parte «protocollo» di CarWeb non l'abbiamo scritta noi: viene da
**AARE** (https://github.com/prototux/AARE, GPL-3.0-or-later, di prototux e collaboratori). CarWeb è GPL-3.0-or-later anche per questo.

## Cosa è copiato e dove
- `aap/` (modulo Kotlin puro): copiato da AARE al commit `04030d190b28b90d130eeb1f62296289e3654ca1` (25/11/2026). Vedi `aap/NOTICE.md`
  per le regole: il codice originale non si riscrive per gusto, le modifiche di CarWeb sono segnate con un commento `// CarWeb:`.
- Adattati dall'app di AARE, con il credito in testa a ogni file: `browser/src/main/java/com/fcaronte/aabrowser/direct/` (collegamento
  wireless in `direct/wireless/`, trasporto USB, controlli dei certificati).
- Definizioni dei messaggi: da **aasdk** (opencardev), `aap/src/main/proto/` (`NOTICE.md` lì dentro).
- `NOTICE.md` nella radice elenca le licenze di terzi: va aggiornato se si copia altro codice.

## Fino a dove abbiamo guardato (aggiornare questa riga ogni volta)
**Ultimo controllo: 21/12/2026, testa di AARE `641432555605df0f00dc1f5af25329965b5cd5dc` (16/12/2026), 447 commit dopo la nostra copia.**
Non è un aggiornamento del modulo: abbiamo solo riportato i singoli pezzi utili, qui sotto.

### Riportato
- `e97ad186` (30/11): audio con Shizuku su Android 16. Senza un'applicazione «shell» il registratore della politica audio prende il
  pacchetto del processo e Android 16 lo rifiuta; da qui `fillShellAppInfo` (uid 2000 e applicazione iniziale) e `AudioRecord.Builder`
  nel servizio (`smartphone/VirtualDisplayAudio.kt`, `VirtualDisplayService.startAudioCapture`).
- `52805de4` (09/12): Wi-Fi a bassa latenza sulla rete dell'autoradio (`direct/wireless/HeadUnitNetwork.kt`, `// CarWeb:`).

### Guardato e NON riportato (con il motivo)
- `#553` / `CodecConfigGate` (16/12): H.264 senza buffer di configurazione. Serviva a una Toyota; da riprendere se un'autoradio mostra
  lo schermo nero con fotogrammi accettati.
- `6a9f9639`, `92544b5ad1`: avvio del video quando l'auto cede lo schermo (Mazda). Da riprendere se un'auto parte nera o in ritardo.
- `789c8c43` (09/12): ridomandare l'audio se l'auto lo rifiuta. Da confrontare con i nostri tentativi in `DirectAudio.scheduleRetry`.
- `8c405592`, `cd931baa`: musica in pausa/ripresa dopo una registrazione, silenzio del telefono: riguardano il lettore di AARE.
- `7d395ea6`, `ca781c02`, `40c1fb9b`, `ed0fcc89`: fiducia USB con seriale che cambia, Wi-Fi che cambia a ogni accensione (`changingWifi`),
  approvazione Wi-Fi con Shizuku: da riguardare se un utente ha questi sintomi.
- Dashboard, videoteca, calendario, manopola Bluetooth, schede delle app: funzioni di AARE che CarWeb non ha.

## Come controllare le novità di AARE
```
curl -s "https://api.github.com/repos/prototux/AARE/commits?path=aap&since=2026-11-25T00:00:00Z&per_page=60"
curl -s "https://api.github.com/repos/prototux/AARE/compare/04030d190b28b90d130eeb1f62296289e3654ca1...main"
```
(l'API di GitHub senza accesso accetta poche richieste all'ora). Per ogni commit utile: leggere il diff (`/commits/<sha>`), riportare
SOLO la correzione, segnarla `// CarWeb:` con il commit d'origine, scrivere qui sopra cosa è stato riportato e cosa no, e aggiornare
la riga «Ultimo controllo». Mai incollare un file intero di AARE senza guardare le nostre modifiche segnate.

## Quando farlo
Quando un utente ha un problema di collegamento, audio o video con un'autoradio o un telefono particolare (Android 16, Xiaomi, Škoda,
Mazda, Toyota…), guardare PRIMA se AARE ha già risolto qualcosa di simile nelle sue issue e nei suoi commit.
