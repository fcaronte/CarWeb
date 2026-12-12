# Impostazioni (pagina unica per Main e Wide)

Una sola pagina web (`https://player.local/settings`) guidata da uno schema: la pagina non conosce nessuna voce,
disegna quello che riceve. **Una impostazione nuova va SEMPRE in due posti**: `pages/SettingsSchema.kt` (riga con
id testo, chiave e `showIf`/`blockedIf` se condizionata) e `pages/SettingsApi.kt`'s `registry` (lettura e scrittura
validata). `SettingsSchemaTest` fallisce se i due non sono d'accordo o manca un testo in una lingua.

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

- `pages/SettingsSchema.kt` — le impostazioni come DATI (sezioni, schede, righe): nessuna dipendenza Android a
  parte gli id delle stringhe.
- `pages/SettingsApi.kt` — legge/scrive i valori veri (`AppSettings` e gli altri oggetti di stato), azioni dei
  pulsanti (`act`), elenchi per la pagina (`data`: preferiti, app, liste, siti con permessi).
- `pages/SettingsSchemaJson.kt` — lo schema trasformato in JSON per la pagina.
- `assets/player/settings.html|js|css` — la pagina: sezioni apribili, −/+ invece di cursori (Wide non trascina),
  riquadri invece di finestre di sistema.
- `ui/SettingsWebScreen.kt` — ospita la pagina sul telefono/Main a schermo intero (non una scheda).
- `ui/SettingsPhoneActions.kt` — cose che SOLO il telefono può fare (selettori file, backup, permessi di sistema,
  liste IPTV con indirizzi/password, riavvio): la pagina li chiede con `AndroidBridge.run(nome)`.
- `ui/SettingsNativeDialogs.kt` — le finestre di sistema per quelle azioni (indirizzi, Xtream, RSS, OPML).
- `ui/SettingsComponents.kt` — pezzi Compose condivisi dalla schermata Impostazioni.

## Dove sono i valori veri
- `settings/AppSettings.kt` — quasi tutte le impostazioni (flag, scale, scelte), inizializzate in
  `CarApplication.onCreate()` (Android Auto può avviare il processo solo per la Wide, senza nessuna Activity).
- `settings/AdBlockSettings.kt`, `settings/SidebarAction.kt`, `settings/TabBarAction.kt`,
  `settings/AutoOpenFavorite.kt`, `settings/AppLocale.kt`, `settings/CacheSize.kt`, `settings/BackupRestoreUtils.kt`
  (vedi anche `docs/index/updates-backup.md`).
- «Altre App»: due gruppi che si aprono (`vapp_shizuku`, `vapp_mirror`) dopo l'interruttore; schermo diviso a parte. Un gruppo si fa con `Group` (riassunto con `summaryKey`, anche senza numero).
- Modalità diretta: tre passi (Permessi, La tua auto, Collega), poi «Avanzate e prove» (certificato, video, auto, prove) e l'interruttore «Android Auto dentro CarWeb» col suo gruppo; schema nello stesso `SettingsSchema.kt`, valori in `direct/DirectState.kt` /
  `direct/DirectCars.kt` / `direct/DirectCertificate.kt` (vedi `docs/index/direct-mode.md`).
