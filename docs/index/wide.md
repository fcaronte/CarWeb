# La Wide (CarWebWide, Car App Library, Android Auto classico)

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/car/` salvo indicazione diversa. `WideScreen.kt`
era un unico file enorme (3937 righe), spezzato il 27-28/11/2026 in `WideScreen` (stato, callback dell'host,
display/presentazione) + funzioni di estensione `internal fun WideScreen.nome()` per argomento — vedi
`docs/struttura-codice.md` per i dettagli del riordino. Per una funzione nuova della Wide: mettila nel file del suo
argomento, non in `WideScreen.kt`.

| File | Argomento |
|---|---|
| `WideScreen.kt` | stato della classe, callback dell'host (Car App Library), display/Presentation |
| `WideDock.kt` | mostra/nasconde il dock (sidebar), `enableDockMode`/`disableDockMode` e il tasto fisso in fondo per passare al menu a ventaglio |
| `WideFab.kt` | tasto rotondo in basso a destra con tema della Main (`appColorScheme`) e dissolvenza: mostra/nasconde il dock o apre il menu completo a ventaglio (`FanMenu`) |
| `WideDockIcons.kt` | icone dei tasti del dock (disegnate a mano, niente icone di sistema) |
| `WideSidebarLayout.kt` | misure della sidebar; con il tasto di Google a sinistra (inset fino al 22%, `LEFT_BUTTON_MAX_WIDTH` in `WideScreen`) la colonna resta sotto di lui e sale solo se serve (`bottomOffset`, `DockOverflow.firstTop`) |
| `WideLayout.kt` | schermo diviso pagina+pagina (`pairMode`), margini |
| `WideFullscreen.kt` | video a schermo intero (margini sotto le fasce dell'host) |
| `WideNavigation.kt` | novità versione; **`closeApp()` qui: Exit termina il processo (killProcess), mai `finishCarApp()`** |
| `WideVoice.kt` | comandi vocali della Wide |
| `WideBluetooth.kt` | mouse/tastiera Bluetooth: tocchi reali (`dispatchTouch`) |
| `WideBtCursor.kt` | disegno del puntatore del mouse Bluetooth |
| `WidePassengerKeyboard.kt` | tastiera passeggero disegnata sulla superficie |
| `WideResume.kt` | ripresa automatica media nella Wide |
| `WideSitePrefs.kt` | AdBlock/desktop-mobile per sito nella Wide, rilevazione DAZN |
| `WidePageWebView.kt` | costruzione della WebView di una pagina (anche la "secondary" dello schermo diviso) |
- `car/WideAppPair.kt` — due app del telefono affiancate (Shizuku): `virtualApp` e `otherApp`, quale riceve i gesti, quando la coppia finisce.
| `WideVirtualApp.kt` | un'app del telefono sul display virtuale, in TextureView sopra la pagina |
| `WideSession.kt` | tocco sulla scheda del player di Android Auto, "Ok Google, apri CarWeb" |
| `WideOverlays.kt` | popup compatto tastiera/microfono |
| `WideJsDialogScreen.kt` | alert/confirm di una pagina |
| `WideSitePermissionScreen.kt` | richiesta permesso di un sito (microfono, posizione, file) |
| `WideSslWarningScreen.kt` | certificato non valido |
| `WideWhatsNewScreen.kt` | novità versione, messaggio lungo |
| `WideDashboardScreen.kt` | indirizzo/comandi della home (vedi `docs/index/home-favorites.md`) |
| `CarServiceWide.kt` | il `CarAppService`/validator dell'host |
| `ClusterSession.kt` | sessione sul cluster (quadro strumenti) di Android Auto (`FEATURE_CLUSTER` nel manifest): prende la `Surface` e mostra `cockpit/CockpitWebHost` |
| `../cockpit/CockpitWebHost.kt`, `../cockpit/CockpitSource.kt` | «Invia al cockpit»: WebView su una `Surface` data da fuori (cluster di Android Auto o encoder della modalità diretta); sorgente e comandi. Lettore: `assets/scripts/cockpit-player.js`; tasto in `assets/scripts/video-fit.js`; barra comandi `ui/CockpitBar.kt` e home della Wide |
| `MainHandOver.kt` | passaggio Wide → Main ("Ok Google, apri CarWeb", tasto player) |

## Cose da NON rompere
- `onGetTemplate()` usa `Action.PAN` standard (senza icona né listener) in `setActionStrip` e `setMapActionStrip` così l'host non disegna tasti sopra la pagina ma continua a inviare `onScroll`; il controllo sidebar/ventaglio sta in `WideDock.kt` e `WideFab.kt` (stessa logica della Main).
- Wide ≠ MainCarActivity: la Wide non ha schede multiple (solo la Main le ha), non guida mai
  (`navigationStarted()` non si chiama MAI).
- Lo schermo diviso della Wide (pagina+app del telefono) è diverso dallo schermo diviso pagina+pagina
  (`WideLayout.pairMode`): il primo usa `smartphone/VirtualSplit.kt`, vedi `docs/index/virtual-apps-shizuku.md`.
- `settings/SidebarAction.kt` è condiviso con la Main (stessa lista di tasti dock, un'unica scelta nelle
  Impostazioni).
- `car/WideDockOverflow.kt`, `settings/DockOverflow.kt` — seconda colonna del dock (tasto ⋯) quando i tasti non ci stanno.
- `car/WideSidebarColors.kt` — colori chiari/scuri di dock, seconda colonna e barra dell'app del telefono.

## Stato recente layout Wide (01/01/2027)

- La modalità dock e la visibilità della sidebar sono persistite in `aa_browser_settings`; il menu a ventaglio usa l’area visibile attuale. La posizione della scheda supporta alto/basso e sinistra/centro/destra, con default alto-centro, ed è applicata a Main, Wide e diretta. La prova in auto/DHU resta da fare.
