# Input esterni (Bluetooth mouse/tastiera, tastiera passeggero, stato di guida)

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

## Mouse e tastiera Bluetooth del telefono, verso lo schermo dell'auto
- `input/BtInput.kt` — regole pure (senza Android, con test): tasti rapidi, limiti/velocità del puntatore,
  pulsanti, rotellina.
- `input/PhoneTrackpad.kt` — lo schermo del telefono come trackpad: gesti puri, con test (1 dito muove, tocco =
  clic, tocco e trascina, 2 dita scorrono, tocco a 2 = indietro, a 3 = home, dito fermo = rivede la scritta).
- `input/BtInputRouter.kt` — smista verso lo schermo dell'auto davanti (Main o Wide): i due `Target` si
  registrano solo mentre sono davanti.
- `BtInputActivity.kt` — la schermata del telefono che cattura davvero (serve sempre aperta: con Android Auto
  davanti sul telefono gli eventi non arrivano a CarWeb).
- `ui/BtInputUi.kt` — lato Main (dove disegnare il puntatore, tasti rapidi da eseguire).
- `ui/DirectBtTarget.kt` — lo schermo della modalità diretta come target.
- `ui/MainBtTarget.kt` — Main come target (tocchi reali ricostruiti), `car/WideBluetooth.kt` +
  `car/WideBtCursor.kt` — Wide come target (gesti dell'host).

## Tastiera passeggero (disegnata dall'app, non quella di Android Auto)
- `input/PassengerKeyboard.kt` — layout QWERTY + lingue (AZERTY, QWERTZ, russo, arabo), lettere accentate.
- `ui/PassengerKeyboardKeys.kt` — misure delle righe di tasti.
- `car/WidePassengerKeyboard.kt` — disegnata in basso sulla superficie della Wide; frecce e conferma da tastierino.
- `input/KeyboardCursor.kt` — il tasto scelto con le frecce su una tastiera disegnata.
- `input/KeyGlide.kt` — freccia dell'auto tenuta premuta: velocità del puntatore.

## Stato di guida (blocco mentre l'auto è in movimento)
- `input/DrivingState.kt` — legge Android Auto (`DRIVING_STATUS`): l'unica fonte, mai controlli nostri (GPS,
  velocità). `null` = non comunicato = nessun blocco.
- `ui/DriveLockCover.kt` — copertura della Main; nella Wide la copertura è in `WideScreen`
  (`driveLockReference`, vedi `docs/index/wide.md`).
- Modalità passeggero (sbocca l'app in movimento): `settings/AppSettings.kt` (`passengerKeyboard`, flag
  modalità passeggero), disclaimer in `ui/SettingsComponents.kt`/Impostazioni.

## Sonda di debug (solo build debug)
`input/WideTouchProbe.kt`, `smartphone/WideTouchMonitor.kt`, `smartphone/WideTouchModel.kt`,
`pages/TouchTestApi.kt` → `assets/player/touchtest.html|js|css` — vedi anche `docs/index/virtual-apps-shizuku.md`.
