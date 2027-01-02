# PROJECT MEMORY - AABrowser

## Stato attuale

- Versione corrente: **3.5** (`versionCode 30`), con novità in `browser/src/main/assets/whatsnew/3.5/` e note in `Release/RELEASE-NOTES-3.5.md`.
- 3.5 include IPTV Automatico/WebView/ExoPlayer (Media3 1.11.2), sincronizzazione A/V da -1000 a +1000 ms, fila canali nativa, boost audio `LoudnessEnhancer` e YouTube beta con NewPipeExtractor 0.27.3. YouTube beta e boost ExoPlayer non sono ancora provati su dispositivo; il player IPTV nativo si ferma in background nella Main.
- L’uscita fullscreen è stata resa robusta su Main e Wide; il fullscreen automatico di YouTube usa il pulsante del player quando disponibile. Test JavaScript 120/120, test Kotlin e APK release risultano passati; restano prove reali su sito/IPTV/auto.
- Le funzioni Wide recenti (FAB, menu a ventaglio, posizione scheda) sono implementate e persistite dove previsto, ma vanno ancora provate in auto/DHU.
- YouTube ExoPlayer: nel log del 01/01 in WiFi il video resta in buffering circa 28 s senza byte video, mentre l'audio continua a scaricarsi; causa non accertata. In precedenza si vedono anche errori HTTP 403 distinti. `NativeVideo.kt` registra stato, byte e numero di richieste inizializzate/avviate/terminate per ciascun flusso, senza indirizzi, per la prossima prova.
- YouTube ExoPlayer: applicata compensazione audio configurabile di `-0,5 dB` solo al player nativo YouTube; il log distingue `originalGainDb`, `compensationDb`, `effectiveGainDb` e `linearGain`. IPTV usa ancora compensazione zero.
- La diagnostica Analytics ora associa gli eventi `TRACK_TYPE_UNKNOWN` al flusso audio/video atteso dalla sorgente, registra lo status HTTP finale osservato (senza URL query) e mantiene distinto `unknown` da audio/video. Gli stall del log precedente non mostrano ancora errori: la richiesta video resta aperta senza byte, quindi non è stata applicata una correzione di rete.
- La diagnostica YouTube assegna ora un `requestId` a ogni DataSpec, registra posizione player all'avvio, età richiesta, bytes, status HTTP, tipo/classe errore, riepilogo delle richieste pendenti e TTL numerico `expire` degli URL (mai il valore dell'URL). `Streams` conserva anche l'età dalla risoluzione all'utilizzo. Gli errori non sono più duplicati tra AnalyticsListener e MediaSourceEventListener.
- Nel log aggiornato (sessione 01:01:57–01:02:31) uno stall reale parte con richieste HTTP 200: la richiesta video resta attiva, il buffer scende a 130 ms e per 15 s riceve 0 byte, mentre l'audio riceve 163840 byte; la riproduzione riprende a 01:02:31 con 13647 ms di buffer. Questo caso non è un 403 né un URL evidentemente scaduto; indica una consegna video CDN/trasporto che si blocca dopo una risposta valida. Il log è stato prodotto prima dell'ultima build con `requestId`, quindi il prossimo test deve usare quell'APK per associare ogni richiesta senza ambiguità.
- Log successivo: il fullscreen automatico di YouTube viene richiesto, ma vari tentativi ExoPlayer ricevono HTTP 403 e ripiegano sul player web; causa del 403 ancora da accertare. La diagnostica distingue gli errori di caricamento audio/video. Nel fullscreen web c'è il tasto ExoPlayer accanto agli altri comandi quando la beta è attiva; da provare su dispositivo.
- YouTube ExoPlayer: `youtube-native.js` passa la velocità salvata (`yt-custom-speed`) finché il sito non l'ha applicata al video; la barra di avanzamento (solo YouTube) è stata vista sul telefono e resa più grande, da riprovare.
- La modalità diretta è stata provata solo su alcuni veicoli e registri utente: Waze/Ford e audio Audi hanno correzioni recenti, ma le prove successive alle modifiche restano aperte.

## TODO aperti

- Nessun TODO della 3.4.1 ancora aperto: le voci su Waze/Ford, Audi, Android Auto, Škoda/Pixel e FAQ risultano sistemate.
- Restano da verificare, se necessario, solo prove ulteriori su dispositivo reale di YouTube beta, boost ExoPlayer, IPTV nativo e uscita/fullscreen automatico.
- Non investigare ulteriormente i problemi già accettati dall’utente: CarWeb e CarWebWide che possono aprirsi insieme, volume TV più basso di Spotify, ritorno alla scheda precedente uscendo da Android Auto e app non identificata che mantiene occupata la TV.

## Decisioni e divieti ancora validi

- Rispondere in italiano; commit e push solo su richiesta. Push ordinario su Gitea (`git push gitea main`), mai su GitHub senza via esplicito.
- Testi dell’app in tutte le 11 lingue; non riscrivere interamente i grandi `strings.xml`.
- Il file APK di prova è `CarWeb-v<versione>.apk` nella cartella comune `/mnt/Code-Server/Progetti/Release/`.
- Per ogni nuova preferenza verificare `BackupRestoreUtils`, `backup_rules.xml` e `data_extraction_rules.xml`: impostazioni dell’utente nel backup, dati specifici del telefono fuori dal backup.
- In modalità diretta non inviare indicazioni al quadro dalla Wide tramite Android Auto nativo: la modalità normale ha la precedenza.
- Non mandare pause a Android Auto per fermare Spotify quando parte la TV: decisione esplicita dell’utente, comportamento da non riproporre.
- Non zittire app con `appops PLAY_AUDIO`; non usare tasti multimediali per fermare app sul display virtuale; non chiudere Android Auto con `am force-stop` durante una sessione.
- I log diagnostici non devono contenere URL, token o dati personali; usare `AppLog`.
- Per il codice, leggere prima il documento `docs/index/` relativo all’argomento e aggiornare l’indice quando si sposta, rinomina o crea un file importante.

## Dove sono finiti i contenuti precedenti

- Storico integrale e sezioni non più operative: `PROJECT_MEMORY_ARCHIVE.md`.
- Dettagli tecnici per argomento: `docs/index/direct-mode.md`, `docs/index/media-pages.md`, `docs/index/web-engine-js.md` e `docs/index/wide.md`.
