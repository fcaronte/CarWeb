# CarWeb: avvisi sul codice e sulle licenze di terzi

CarWeb è distribuito con la GPL-3.0-or-later (vedi `LICENSE`). Contiene codice e definizioni di altri progetti, con le loro licenze:

- **AARE** (https://github.com/prototux/AARE, GPL-3.0-or-later): il modulo `aap/` (copiato al commit
  `04030d190b28b90d130eeb1f62296289e3654ca1`, vedi `aap/NOTICE.md`) e i file in
  `browser/src/main/java/com/fcaronte/aabrowser/direct/` che lo dichiarano nel commento in testa (collegamento wireless, trasporto
  USB, controlli dei certificati).
- **aasdk** (https://github.com/opencardev/aasdk, GPL-3.0-or-later): le definizioni dei messaggi in `aap/src/main/proto/`
  (vedi `aap/src/main/proto/NOTICE.md`).
- **NewPipeExtractor** (https://github.com/TeamNewPipe/NewPipeExtractor, GPL-3.0-or-later): libreria, usata com'è come
  dipendenza (`gradle/libs.versions.toml`), che ricava i flussi dei video per YouTube nell'ExoPlayer (beta). Copyright dei
  suoi autori (Team NewPipe).
- **Media3 / ExoPlayer** (https://github.com/androidx/media, Apache 2.0): motore di riproduzione nativo per la TV e YouTube.
- **Shizuku API**, **hls.js**, **mpegts.js**, **zxing**, **Coil** e altre librerie (Apache 2.0 e simili): le loro licenze sono
  nelle cartelle `browser/src/main/assets/player/lib/` e nelle dipendenze indicate in `gradle/libs.versions.toml`.

Le modifiche fatte da CarWeb al codice di AARE sono segnate con un commento «CarWeb:» e nella cronologia git. Per rispondere alla
GPL il codice sorgente di ogni versione è nel tag corrispondente del repository.

Non affiliato né approvato da Google. Android Auto è un marchio di Google LLC.
