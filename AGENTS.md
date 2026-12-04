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
