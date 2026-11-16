# AABrowser

Contesto e regole del progetto, caricati automaticamente a ogni sessione di Claude Code
(terminale o plugin di Android Studio):

@AABrowser.md
@PROJECT_MEMORY.md

Archivio storico: `PROJECT_MEMORY_ARCHIVE.md` (nella radice) contiene lo storico completo dei lavori, con data, richiesta dell'utente e commit, e la lista dei file modificati per ogni lavoro. Non è caricato automaticamente: consultarlo solo quando serve lo storico di qualcosa. `PROJECT_MEMORY.md` deve restare sotto i 100k caratteri: lo storico nuovo va nell'archivio, non nel file principale.

## Verifica compilazione

```
./gradlew --offline :browser:compileDebugKotlin
```

Test: `./gradlew --offline :browser:testDebugUnitTest` (Kotlin) e `node --test browser/src/test/js/` (titoli dei brani, `assets/player/track-parser.js`).
