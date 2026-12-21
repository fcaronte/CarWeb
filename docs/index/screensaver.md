# Salvaschermo delle schermate dell'auto

- `saver/Saver.kt`: tipi, attesa senza tocchi (`SaverIdle`), indirizzi e YouTube (`SaverAddress`); test `SaverTest`.
- `saver/SaverSettings.kt` (prefs `screensaver`), `saver/SaverFiles.kt` (copie in `noBackupFilesDir/saver`), `saver/SaverApi.kt` (anche `/api/saver/music`: la musica sul salvaschermo, opzione `saver_music`, letta da `NowPlaying.snapshot` in `ui/NowPlayingBar.kt`),
  `saver/SaverWebView.kt` (WebView comune e script «c'è un video che suona»).
- Pagina: `assets/player/saver.html|css|js` (servita da `pages/LocalPlayer.kt`, `/saver`); test `test/js/saver.test.js`.
- Schermate: `car/WideSaver.kt` (Wide; agganci in `WideScreen`, `WideNavigation`, `WideDock`, `WideBluetooth`),
  `ui/ScreenSaverOverlay.kt` (Main; agganci in `MainScreen`, `CarKnobFrame`); mouse e tastiera Bluetooth in `input/BtInputRouter.kt`.
- Impostazioni: sezione sola «Salvaschermo» (`saver()` in `pages/SettingsSchema.kt`): opzioni in comune per Main e Wide, «Attivo su» = `scope` (both|main|wide) in `SaverSettings`, che migra da sé le vecchie chiavi `*_main`/`*_wide`; file e indirizzo solo dal telefono (`ui/SettingsPhoneActions.kt`).
- Sullo schermo del dispositivo (smartphone, stereo Android) parte da solo solo con `saver_on_device` (`SaverSettings.onDevice`, agganciato in `MainScreen`); barra della musica nella home: `now_playing_bar` (`AppSettings.nowPlayingBar`, `DashboardScreen`).
