# Indice del codice, per agenti (04/12/2026)

Serve a non cercare a caso: prima di leggere o modificare una parte dell'app, apri QUESTO file, scegli il file
dell'argomento giusto nella tabella sotto, leggi SOLO quello (e solo i file di codice che nomina), poi lavora. Non
leggere tutti i file dell'indice per un lavoro che riguarda un solo argomento.

**Percorsi**: salvo indicazione diversa, sono relativi a `browser/src/main/java/com/fcaronte/aabrowser/` (così
`direct/DirectSession.kt` = `browser/src/main/java/com/fcaronte/aabrowser/direct/DirectSession.kt`). I file di
risorse web sono relativi a `browser/src/main/assets/`.

**Prima di tutto**: per le regole del progetto (licenza, lingua, convenzioni, decisioni architetturali già prese)
leggi `/mnt/Code-Server/Progetti/CarWeb/CarWeb.md` e `/mnt/Code-Server/Progetti/CarWeb/PROJECT_MEMORY.md` — questo
indice dice DOVE sta il codice, quei due file dicono PERCHÉ è fatto così e cosa è già stato deciso o provato.

| Argomento | File indice | Quando leggerlo |
|---|---|---|
| Modalità diretta (AAP, protocollo, video, tocchi, wireless, auto ricordate) | [direct-mode.md](direct-mode.md) | lavoro sul protocollo Android Auto diretto, l'autoradio come "head unit", USB/wireless, certificati |
| App del telefono sullo schermo virtuale (Shizuku, schermo diviso, mirroring) | [virtual-apps-shizuku.md](virtual-apps-shizuku.md) | "Altre App", schermo diviso, display virtuali, tocchi su un'app esterna |
| La Wide (Car App Library, Android Auto classico) | [wide.md](wide.md) | qualunque file `car/Wide*.kt`, dock, sidebar, schermo intero, Bluetooth nella Wide |
| La Main (schede, browser classico, WebView) | [main-browser.md](main-browser.md) | `ui/MainScreen.kt`, `ui/Browser*.kt`, `model/TabManager.kt`, popup, dettatura |
| Motore web e script iniettati (AdBlock, popup, desktop/mobile, DAZN, Spotify, YouTube, SponsorBlock, zoom video) | [web-engine-js.md](web-engine-js.md) | script JS iniettati nelle pagine, `web/*.kt`, `adblock/*.kt`, `assets/scripts/*.js` |
| CarWeb Media (TV, Radio, Podcast, lettore locale, IPTV) | [media-pages.md](media-pages.md) | `pages/LocalPlayer.kt`, `player/*.kt`, `assets/player/*` |
| Sessione multimediale, player di Android Auto, ripresa automatica | [media-session-audio.md](media-session-audio.md) | `mediaservice/*.kt`, ripresa automatica (Main/Wide/app del telefono), focus audio |
| Impostazioni (pagina unica Main+Wide) | [settings.md](settings.md) | `pages/Settings*.kt`, `ui/Settings*.kt`, `assets/player/settings.*` |
| Salvaschermo (Main e Wide) | [screensaver.md](screensaver.md) | `saver/*.kt`, `assets/player/saver.*`, attesa senza tocchi |
| Home e preferiti | [home-favorites.md](home-favorites.md) | `pages/HomeApi.kt`, `model/Favorite*.kt`, `ui/DashboardScreen.kt`, `assets/home/*` |
| Telefono, messaggi, voce | [phone-voice.md](phone-voice.md) | `phone/*.kt`, `voice/*.kt`, comandi vocali, chiamate, notifiche |
| Input esterni (Bluetooth mouse/tastiera, tastiera passeggero, stato di guida) | [input-devices.md](input-devices.md) | `input/*.kt`, `ui/BtInputUi.kt`, `ui/MainBtTarget.kt`, `ui/PassengerKeyboardKeys.kt` |
| Aggiornamenti e backup | [updates-backup.md](updates-backup.md) | `update/*.kt`, `settings/BackupRestoreUtils.kt`, KingInstaller, repository GitHub |
| Compilare, testare, provare | [testing-build.md](testing-build.md) | comandi gradle, test JS/Kotlin, come provare una pagina senza l'emulatore |

## Altri documenti utili (non duplicati qui)
- `docs/aare-upstream.md`: origine del protocollo (AARE), cosa abbiamo riportato e come cercare le novità del progetto di origine.
- `docs/modalita-diretta.md`: stato e tappe della modalità diretta (storico del progetto, non un indice del codice).
- `docs/struttura-codice.md`: cosa si è spostato dove nel riordino del 27-28/11/2026 (file grandi spezzati per argomento).
- `PROJECT_MEMORY_ARCHIVE.md`: storico completo dei lavori passati, con data/richiesta/commit.

## Manutenzione di questo indice
Quando si sposta, rinomina o crea un file importante, o si aggiunge un argomento nuovo, aggiorna il file di indice
giusto (e questa tabella se è un argomento nuovo). Non serve descrivere ogni dettaglio: basta che chi legge l'indice
sappia in quale file cercare.
