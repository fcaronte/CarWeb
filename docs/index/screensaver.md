# Salvaschermo delle schermate dell'auto

- `saver/Saver.kt`: tipi, attesa senza tocchi (`SaverIdle`), indirizzi e YouTube (`SaverAddress`); test `SaverTest`.
- `saver/SaverSettings.kt` (prefs `screensaver`), `saver/SaverFiles.kt` (copie in `noBackupFilesDir/saver`), `saver/SaverApi.kt`,
  `saver/SaverWebView.kt` (WebView comune e script «c'è un video che suona»).
- Pagina: `assets/player/saver.html|css|js` (servita da `pages/LocalPlayer.kt`, `/saver`); test `test/js/saver.test.js`.
- Schermate: `car/WideSaver.kt` (Wide; agganci in `WideScreen`, `WideNavigation`, `WideDock`, `WideBluetooth`),
  `ui/ScreenSaverOverlay.kt` (Main; agganci in `MainScreen`, `CarKnobFrame`); mouse e tastiera Bluetooth in `input/BtInputRouter.kt`.
- Impostazioni: `saverCards()` in `pages/SettingsSchema.kt` (nelle sezioni app e wide); file e indirizzo solo dal telefono (`ui/SettingsPhoneActions.kt`).
