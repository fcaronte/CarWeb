# AABrowser

Contesto e regole del progetto, caricati automaticamente a ogni sessione di Claude Code
(terminale o plugin di Android Studio):

@CarWeb.md
@PROJECT_MEMORY.md
@AGENTS.md

Archivio storico: `PROJECT_MEMORY_ARCHIVE.md` (nella radice) contiene lo storico completo dei lavori, con data, richiesta dell'utente e commit, e la lista dei file modificati per ogni lavoro. Non è caricato automaticamente: consultarlo solo quando serve lo storico di qualcosa. `PROJECT_MEMORY.md` deve restare sotto i 100k caratteri: lo storico nuovo va nell'archivio, non nel file principale.

## Indice del codice per gli agenti

`docs/index/INDEX.md` dice in quale file si trova ogni parte del codice (modalità diretta, app Shizuku, Wide, Main,
script iniettati, CarWeb Media, impostazioni, home/preferiti, telefono/voce, input esterni, aggiornamenti/backup,
test). Prima di delegare un lavoro su una parte specifica a un sub-agente (Explore, general-purpose, ecc.), dire
nel prompt di leggere prima il file di indice giusto (o `docs/index/INDEX.md` se non è chiaro quale), invece di
lasciarlo cercare a caso con grep. Aggiornare il file di indice giusto quando si sposta, rinomina o crea un file
importante.

## Verifica compilazione

```
./gradlew --offline :browser:compileDebugKotlin
```

Test: `./gradlew --offline :browser:testDebugUnitTest` (Kotlin) e `node --test browser/src/test/js/` (titoli dei brani, `assets/player/track-parser.js`).
