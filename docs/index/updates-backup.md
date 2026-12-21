# Aggiornamenti e backup

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

## Aggiornamenti
- `update/GitHubRepo.kt` — l'UNICO file che conosce i nomi del repository (`CarWeb` nuovo, `AABrowser` vecchio,
  controllati in quest'ordine finché il rename non risponde); non scrivere il nome/indirizzo del repository altrove.
- `update/UpdateManager.kt` — scarica/verifica la release (pacchetto, certificati di firma, versione più nuova).
- `update/UpdateDownloadReceiver.kt` / `update/UpdateStartReceiver.kt` (non esportato: solo il `PendingIntent`
  dell'app lo raggiunge) — notifica di aggiornamento disponibile, "Scarica".
- Installazione: apre **KingInstaller** (`com.example.kinginstaller`, `.MainActivity`) con un APK già verificato
  dall'app stessa (KingInstaller installa senza chiedere altro). Mai passargli un file non controllato.

## Backup
- `settings/BackupRestoreUtils.kt` — file di backup (selettore Android, non percorsi letti a mano): preferiti,
  impostazioni, AdBlock, permessi siti, liste TV/Radio/Podcast (CON indirizzi/password, SOLO nel file, mai nel
  backup di Google), `media_pages`. FUORI: certificati accettati, cartella file scelta, stato aggiornamenti,
  `direct_cars.xml`/`direct_aa.xml` (Bluetooth/stato Android Auto, mai in nessun backup).
- `player/MediaPages.kt` + `assets/player/store.js` — stato delle pagine CarWeb Media, nel backup di Google
  (nessun indirizzo/password lì).

Aggiunti il 21/12/2026: nel file anche `SMARTPHONE_FAVORITES` (le app con la stella); fuori dal file la chiave `direct_wireless_release_bt_car`
(`DEVICE_KEYS`: indirizzo Bluetooth di questo telefono, un ripristino non la tocca); fuori da entrambi i backup di Google anche `player_restart.xml`
e `direct_mode.xml`. La regola da seguire a ogni preferenza nuova è in `AGENTS.md` («Regola: backup e ripristino delle impostazioni»).

## Regole da non rompere
- Mai installare un file non verificato (pacchetto, certificati, versione) tramite KingInstaller.
- Un nuovo file di preferenze legato A QUESTO TELEFONO (Bluetooth, token, certificati) va escluso in ENTRAMBI i
  posti: la lista di `BackupRestoreUtils.PREFS` e il file delle regole di backup Android.
