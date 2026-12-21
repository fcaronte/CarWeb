# Modulo `aap` (protocollo di Android Auto, lato telefono)

Copiato da **AARE** (https://github.com/prototux/AARE), cartella `aap/`, al commit
`04030d190b28b90d130eeb1f62296289e3654ca1` (25/11/2026). Licenza **GPL-3.0-or-later**, la stessa di CarWeb dalla prima release
dopo la 2.9 (vedi `LICENSE` nella radice). Copyright degli autori di AARE.

Le definizioni dei messaggi (`src/main/proto/aap_protobuf`) vengono da **aasdk**
(https://github.com/opencardev/aasdk), Copyright (C) 2018 f1x.studio (Michal Szwaj) e la comunità OpenCarDev,
GPL-3.0-or-later; le modifiche di AARE sono spiegate in `src/main/proto/NOTICE.md`.

## Regole per questo modulo

- Il codice originale non si riscrive per gusto: le modifiche di CarWeb si segnano con un commento `// CarWeb:` così si
  distinguono dal codice di AARE e si possono riportare gli aggiornamenti dell'origine (si confronta con il commit sopra).
- Un aggiornamento dall'origine si fa copiando di nuovo la cartella, riapplicando le modifiche `// CarWeb:` e aggiornando il
  commit scritto qui.
- Il modulo è Kotlin puro (JVM 17): niente Android qui dentro. Quello che serve ad Android (USB, MediaCodec, display, Shizuku)
  sta nel pacchetto `com.fcaronte.aabrowser.direct` dell'app.
- Si prova sul PC: `./gradlew :aap:test`; `./gradlew :aap:runPhoneSim` avvia un «telefono» da scrivania sulla porta TCP 5277.

## Aggiornamenti dall'origine
Cosa è stato riportato da AARE dopo la copia, cosa no e fino a quale commit l'abbiamo guardato: `docs/aare-upstream.md`.
