# Compilare, testare, provare (senza telefono/auto quando possibile)

## Comandi
- Compilare: `./gradlew --offline :browser:compileDebugKotlin -q`
- Test Kotlin: `./gradlew --offline :browser:testDebugUnitTest -q`
- Test del modulo protocollo (AAP): `./gradlew --offline :aap:test -q`
- Test JavaScript (Node, titoli brani e altri moduli puri): `node --test browser/src/test/js/`
- Build di release (per generare l'APK di prova): `./gradlew --offline :browser:assembleRelease -q`
- L'APK risultante va copiato come `CarWeb-v2.9.apk` in `/mnt/Code-Server/Progetti/CarWeb-release/` (nome fisso,
  un solo file in quella cartella).

## Provare una pagina web dell'app senza l'emulatore
Il comando `chromium` (Chrome for Testing, headless) è già pronto nella home (`~/README.md`): usarlo per le
pagine di `assets/player/`, `assets/home/`, `assets/scripts/` con un server/mock locale, invece di scrivere "non
provato in un browser". Non è un emulatore Android: non prova Shizuku, Android Auto, Bluetooth, modalità diretta
vera, display virtuali.

## Cosa NON si può provare senza un'auto o un dispositivo vero
Modalità diretta con un'autoradio vera, Bluetooth dell'auto, microfono dell'auto, app del telefono sullo schermo
dell'auto (Shizuku/display virtuali), Android Auto classico e la Wide (servono il DHU di Google o l'auto),
mouse/tastiera Bluetooth reali, mirroring Accessibilità reale.

## Convenzioni del repository (vedi anche CLAUDE.md/PROJECT_MEMORY.md)
- Rispondere all'utente in italiano.
- Commit per correzione/fix logico distinto quando l'utente lo chiede esplicitamente a passi; mai commit/push
  senza una richiesta esplicita.
- Push solo su Gitea (`git push gitea main`); mai su GitHub prima di un rilascio deciso dall'utente.
- Testi utente-visibili nelle 11 lingue (`values`, `values-ar`, `-de`, `-es`, `-fr`, `-hi`, `-hu`, `-it`, `-pt`,
  `-ru`).
- `PROJECT_MEMORY.md` sotto i 100k caratteri: lo storico più vecchio va in `PROJECT_MEMORY_ARCHIVE.md`.
- Mai tradurre "mirroring" in italiano nei testi/commenti del progetto.
