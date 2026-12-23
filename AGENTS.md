# AABrowser (CarWeb): istruzioni per gli agenti

Questo file è per qualsiasi agente AI che lavora su questo repository (non solo Claude). Leggi in quest'ordine:

1. `CarWeb.md`: architettura, funzioni, regole per chi modifica il codice (sezione 4).
2. `PROJECT_MEMORY.md`: stato attuale, decisioni architetturali e TODO. È il file da aggiornare a fine lavoro (sezione 0 di `CarWeb.md`).
3. `PROJECT_MEMORY_ARCHIVE.md`: storico completo dei lavori, da consultare solo quando serve. Non caricarlo per intero.
4. `docs/index/INDEX.md`: in quale file sta ogni parte del codice (modalità diretta, app Shizuku, Wide, Main,
   script iniettati, CarWeb Media, impostazioni, home/preferiti, telefono/voce, input esterni, aggiornamenti/backup,
   test). Prima di delegare un lavoro su una parte specifica a un sub-agente, dirgli di leggere prima il file di
   indice giusto (o `docs/index/INDEX.md` se non è chiaro quale), invece di farlo cercare a caso con grep.
   Aggiornare il file di indice giusto quando si sposta, rinomina o crea un file importante.
5. `docs/aare-upstream.md`: da dove viene il protocollo della modalità diretta (AARE), cosa abbiamo già riportato e come cercare le novità.

Regole base:
- Comunicazione con l'utente in **italiano**; le note di rilascio sono bilingui (italiano prima, inglese dopo).
- `PROJECT_MEMORY.md` deve restare sotto i **100k caratteri**: lo storico nuovo va nell'archivio.
- Commit e push su **`main`**, senza rami nuovi.
- Dipendenze solo in `gradle/libs.versions.toml`.
- Log: mai URL, token o dati personali in chiaro (passare da `AppLog`).

Comandi:
- Compilazione: `./gradlew --offline :browser:compileDebugKotlin`
- Test Kotlin: `./gradlew --offline :browser:testDebugUnitTest`
- Test JavaScript: `node --test browser/src/test/js/`
- APK di debug: `./gradlew --offline :browser:assembleDebug`

## Come si lavora qui (regole che non stanno nel codice)
- **Commit e push solo quando l'utente lo chiede.** Il push normale è su **Gitea**: `git push gitea main`. **GitHub** (remote `github`) si
  tocca solo per una release e solo se l'utente lo chiede; mai riscrivere la storia di `main` (push forzato) senza che l'utente lo
  chieda; se lo chiede, `--force-with-lease`.
- **Apk di prova**: `./gradlew --offline -q :browser:testDebugUnitTest :browser:assembleRelease`, poi copiare
  `browser/build/outputs/apk/release/CarWeb-vX.Y.apk` in `/mnt/Code-Server/Progetti/CarWeb-release/` **con lo stesso nome, sovrascrivendo**
  (X.Y = versione in corso). Un nome speciale (per esempio `-bt-test`) solo per condividere una prova su GitHub, e va tolto dopo.
- **Testi dell'app in 11 lingue** (`values`, `-ar`, `-de`, `-es`, `-fr`, `-hi`, `-hu`, `-it`, `-pt`, `-ru`, `-zh`): `SettingsSchemaTest` fallisce
  se manca una lingua. Mai cancellare e riscrivere un `strings.xml`: sono grandi e già tradotti.
- **Registro diagnostico**: le righe utili restano anche in release (sono quelle che gli utenti ci mandano); mai pacchetti, indirizzi o dati
  personali. L'orario del server è UTC, quello dei registri dei telefoni è locale (di solito CET, +1).
- **Memoria del progetto**: `PROJECT_MEMORY.md` < 100k caratteri; le voci vecchie di «Recent Updates» vanno in `PROJECT_MEMORY_ARCHIVE.md`.
  Le regole che durano (cosa NON rifare) vanno nella sezione 3 «Architectural Decisions».
- **Cose provate e tolte, da non rifare**: zittire un'app con `appops PLAY_AUDIO` (rompe il suo audio, `cmd appops set <pkg> PLAY_AUDIO allow`
  lo ripara); usare i tasti multimediali per fermare un'app sul display virtuale (vanno alla sessione attiva, per esempio Spotify);
  chiudere Android Auto da soli con `am force-stop` a sessione in corso (sul Xiaomi si portava via anche CarWeb): resta solo per «Esci».

## Regola: backup e ripristino delle impostazioni (da controllare ogni volta)
Ogni volta che si aggiunge una **preferenza nuova** o un **file di preferenze nuovo** (`getSharedPreferences`), chiedersi dove va:
- vale per l'utente e per qualunque telefono (scelte, elenchi) → deve stare nel backup: il file di preferenze nella lista `PREFS` di
  `settings/BackupRestoreUtils.kt` (le chiavi nuove di un file già in lista ci sono da sole);
- vale solo per QUESTO telefono (indirizzi Bluetooth, certificati, chiavi, token, orari dell'ultima volta, stato di Android Auto) → fuori da
  entrambi i backup: se è un file intero, in `BackupRestoreUtils` non lo si mette e lo si esclude in `res/xml/backup_rules.xml` **e**
  `res/xml/data_extraction_rules.xml` (cloud e device-transfer); se è una chiave dentro un file in lista, in `DEVICE_KEYS` di `BackupRestoreUtils`
  (non va nel file e un ripristino non la tocca).
Controllare anche che il ripristino non perda le scelte nuove (prova: esporta, cambia, importa). Ultimo controllo: 21/12/2026.

## Registri degli utenti e prove sul campo
- Gli utenti mandano il registro dall'app (pressione lunga sul logo GitHub nelle Impostazioni) e a volte audio o foto; chi riceve il file
  lo cerca per tag: `AapProtocol`, `DirectMode`, `DirectAudio`, `HeadUnitSession`, `DirectStats`, `ShizukuAppBridge`, `CarMediaService`,
  `AppAudioFocus`, `VirtualAppAudio`. Prima di fidarsi di una diagnosi di un utente, verificarla nel codice e nelle ore del registro.
- Chi prova e aiuta va citato nelle novità e nelle note di GitHub (senza chiocciola davanti al nome, che su GitHub avvisa la persona):
  al 23/12/2026 ci sono **architettorei** (Xiaomi + Audi via USB) e **Sofiane** (utente francese con la Renault in verticale: margine in basso e prove).

## Release e documenti per gli utenti
- Formato fisso delle note di GitHub e regole di pubblicazione: sezione «Release Changelog Generation Standard» di `CarWeb.md` (italiano prima, poi
  inglese, link per scaricare, **link alle FAQ subito sotto**, avviso KingInstaller, sezione di sostegno al progetto in fondo; i ringraziamenti a chi ha provato vanno nelle voci delle novità). Le novità nell'app stanno in
  `browser/src/main/assets/whatsnew/<versione>/<lingua>.txt`.
- `FAQ.md` (radice, italiano e inglese) raccoglie le domande che si ripetono; il tasto «FAQ» delle Impostazioni apre la sua pagina su GitHub
  (`GitHubRepo.faqUrl`): **deve essere già su GitHub (`main`) prima di una release**. Una risposta nuova che si ripete va aggiunta lì.
- La modalità diretta e il suo codice di AARE: `docs/aare-upstream.md` (cosa è copiato, cosa è stato riportato, come controllare le novità
  del progetto di origine). Va aggiornato ogni volta che si guarda AARE.

## Come si pubblica una release (procedura usata per la 3.3, 21/12/2026)
Funziona senza `gh` (non è installato): solo `git` e Python. L'utente ha detto (21/12/2026) che le note e la pubblicazione le fa l'agente da solo
**quando lui dà il via** (la 3.4 aspetta i riscontri di architettorei e della prova sulla Škoda/Pixel 7); senza il via non si tocca GitHub.
1. **Versione**: `browser/build.gradle` (`versionCode` +1, `versionName` nuovo, per esempio 3.4). README: l'etichetta «novità di» passa alla versione nuova.
2. **Novità nell'app**: cartella `browser/src/main/assets/whatsnew/<versione>/` con `it.txt` e `en.txt` (punti con «• », come la 3.3; chi ha provato va citato, senza chiocciola).
3. **Note di GitHub**: file `/mnt/Code-Server/Progetti/CarWeb-release/RELEASE-NOTES-<versione>.md` nel formato fisso di `CarWeb.md` («Release Changelog
   Generation Standard»): scarica, FAQ, avviso KingInstaller, italiano poi inglese, sostegno al progetto. Il link è
   `https://github.com/fcaronte/CarWeb/releases/download/<versione>/CarWeb-v<versione>.apk`.
4. **Controlli**: `./gradlew --offline -q :browser:testDebugUnitTest :browser:assembleRelease` e `node --test browser/src/test/js/`; l'APK è
   `browser/build/outputs/apk/release/CarWeb-v<versione>.apk`, **firmato con la chiave dell'utente** (variabili `KEYSTORE_*` di `browser/build.gradle`; stessa dell'app installata: un'altra
   chiave, per esempio quella di debug, non aggiornerebbe: controllare il certificato con `apksigner verify --print-certs`); copiarlo in `CarWeb-release/` con quel nome. `FAQ.md` deve essere già su `main` di GitHub.
5. **Commit e push**: commit «CarWeb <versione>: versione N e Novità in app», `git push gitea main`, poi (solo con il via) `git push github main`.
6. **Pubblicazione** (API di GitHub, credenziale da `git credential fill` con `protocol=https`, `host=github.com`: mai stampare né salvare il token):
   `GET /repos/fcaronte/CarWeb/releases/tags/<versione precedente>` per copiare il nome della release (si cambia solo il numero), poi `POST /releases`
   come **bozza** (`tag_name`, `name`, `body` = le note), `POST` dell'APK all'`upload_url` (`?name=CarWeb-v<versione>.apk`, tipo
   `application/vnd.android.package-archive`), controllo di dimensione e stato dell'asset, `PATCH` con `draft:false` e `make_latest:"true"`.
7. **Verifica finale**: scaricare dall'indirizzo pubblico e confrontare dimensione e SHA-256 con il file locale; dire all'utente il link della release.
Il tag lo crea la pubblicazione (sul ramo predefinito: per questo `main` va spinto prima). Il workflow `build.yml` (avvio a mano, segreti della chiave) non è stato usato per la 3.3: la via è l'APK costruito qui. Una release è visibile a tutti e il tag non si cambia: in caso di dubbio fermarsi prima del passo 6.
