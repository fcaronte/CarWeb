# La Main (schede, browser classico, WebView)

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa. `BrowserScreen.kt` e
`MainScreen.kt` erano file enormi, spezzati il 27-28/11/2026 — vedi `docs/struttura-codice.md`.

## Entrata e schermata principale
- `MainActivity.kt` — attività sul telefono.
- `MainCarActivity.kt` — attività in auto (Android Auto classico; NON usata in modalità diretta, che usa una
  `Presentation` propria, vedi `docs/index/direct-mode.md`).
- `ui/MainScreen.kt` — il composable principale: `when (currentScreen)` tra Browser/Dashboard/Impostazioni/schede.
  Lasciato intero di proposito (molto stato condiviso); le parti isolabili sono già fuori:
  - `ui/MainStartup.kt` — prima schermata all'avvio (reindirizzamento, ripresa, pagina iniziale).
  - `ui/MainVoicePlan.kt` — esecuzione comandi vocali sulle schede.
  - `ui/SiteToggles.kt` — scudo AdBlock e scelta desktop/mobile del sito nella barra/menu.
  - `ui/MainResume.kt` — ripresa chiesta alla Main già aperta (riconnessione Android Auto).
  - `ui/MainBtTarget.kt` — Main come target del mouse/tastiera Bluetooth.
  - `ui/MainDock.kt` — dock (sidebar), stessa lista di `SidebarAction` della Wide.
  - `ui/NavigationOverlay.kt` — tasto rotondo / menu radiale (alternativa al dock). La forma del ventaglio (angoli, lati, cerchio al centro) è in `settings/FanMenu.kt`.
  - `ui/MainSettingsShortcut.kt` — tasto rapido "Impostazioni" (pressione prolungata sull'icona app).

## Una scheda (WebView)
- `ui/BrowserScreen.kt` — stato/effetti della scheda, ripresa automatica video YouTube.
- `ui/BrowserBridge.kt` — l'`AndroidBridge` di una scheda (eredita i metodi comuni da `web/PageBridge.kt`, vedi
  `docs/index/web-engine-js.md`).
- `ui/BrowserChromeClient.kt` — file chooser, popup/nuove finestre, fullscreen, permessi sito, JS dialog.
- `ui/BrowserWebViewClient.kt` — user agent/tema a inizio pagina, quali link si aprono dove (app virtuali, intent,
  PopupGuard, DAZN, store), SSL, injection script a fine pagina.
- `ui/BrowserTabSetup.kt` — impostazioni/cookie/tema/script di avvio della WebView (una volta, alla creazione).
- `ui/BrowserPopupWindow.kt` — finestra di un popup (login, finestra apribile da script) sopra la scheda.
- `ui/BrowserDictation.kt` — dettatura nel campo della pagina.
- `ui/VirtualAppTab.kt` — scheda con un'app del telefono, vedi `docs/index/virtual-apps-shizuku.md`.
- `ui/HeadUnitTab.kt` — scheda «Android Auto» (Android Auto vero dentro CarWeb, anche a schermo intero in auto), vedi `docs/index/direct-mode.md`.
- `model/TabManager.kt` — lista schede in memoria (`object`, NON persistita su disco, sopravvive a una
  ricomposizione Compose ma non a un riavvio del processo).
- `ui/PersistentTabBar.kt` — barra delle schede; `ui/TabBarToggle.kt` (nascosta a mano con un'app aperta);
  `ui/TabManagerScreen.kt` — gestore schede a schermo intero; `settings/TabBarAction.kt` (tasti a destra).
- `ui/PageResumeCheck.kt` — forza un ridisegno se la pagina resta ferma al ritorno davanti.
- `ui/FullscreenRestore.kt` — richiede di nuovo il fullscreen al ritorno dal background.

## Popup/overlay comuni a Main e Wide (ognuno ha la sua versione per schermata)
`ui/JsDialogPopup.kt`, `ui/SitePermissionPopup.kt`, `ui/SslWarningPopup.kt`, `ui/QRCodeOverlay.kt`,
`ui/SearchOverlay.kt`, `ui/InputSelectionPopup.kt` (tastiera/microfono), `ui/CallOverlay.kt`,
`ui/WhatsNewDialog.kt`, `ui/PhoneBackHandler.kt` (tasto Indietro: risponde l'ultimo overlay aperto).

## Preferiti e modifica
`model/FavoriteSite.kt`, `model/FavoritesRepository.kt`, `model/FavoritesViewModel.kt`, `model/FavoriteEdits.kt`,
`ui/EditFavoriteScreen.kt`, `ui/FavoriteCard.kt` — vedi anche `docs/index/home-favorites.md`.

## Condivisione dal telefono verso CarWeb
`ShareToCarActivity.kt`, `utils/CarShareTarget.kt`, `web/SharedLink.kt`, `player/SharedMedia.kt`.
- `settings/DockOverflow.kt` — quando i tasti di `ui/MainDock.kt` non ci stanno: seconda colonna dal tasto ⋯.
