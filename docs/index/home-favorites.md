# Home (Main e Wide) e preferiti

Percorsi relativi a `browser/src/main/java/com/fcaronte/aabrowser/` salvo indicazione diversa.

## Preferiti (un'unica logica, usata da entrambe le home)
- `model/FavoriteEdits.kt` — aggiungere/cambiare/togliere/spostare, SENZA Android: usata sia dalla Main che dalla
  Wide, così le due fanno le stesse cose allo stesso modo (niente pagine di CarWeb o app tra i preferiti, nessun
  doppione, i preferiti di serie non si eliminano né cambiano indirizzo).
- `model/FavoriteSite.kt` — il modello di un preferito.
- `model/FavoritesRepository.kt` — lista salvata, migrazioni, `notifyExternalChange()` (va chiamato da fuori una
  composizione dopo aver scritto la lista, altrimenti la Main resta con la copia vecchia in memoria).
- `model/FavoritesViewModel.kt` — la lista in memoria per la Main.
- `smartphone/FavoriteAppsManager.kt` — app del telefono con la stella (nomi pacchetto, ordine).

## Home della Main
- `ui/DashboardScreen.kt` — titolo/versione, microfono, ricerca, matita, schede dei preferiti, avviso
  aggiornamento, tasti in basso (Riprendi/Impostazioni).
- `ui/NowPlayingBar.kt` — barra «in riproduzione» (titolo, artista, copertina, indietro/pausa/avanti) sopra i tasti in basso, solo in modalità diretta: legge le sessioni multimediali del telefono (Spotify ecc.) con l'accesso alle notifiche di `MessageListener`; senza quell'accesso resta nascosta.
- `ui/EditFavoriteScreen.kt` — modulo di modifica (nome, indirizzo, favicon, colori, desktop/zoom).
- `ui/FavoriteCard.kt` — una scheda preferito o app con la stella; `AndroidAutoCard`: tessera «Android Auto» (solo con `headUnitEnabled`, icona da `HeadUnitState.icon`).

## Home della Wide (pagina web, non Compose)
- `pages/HomeApi.kt` — serve `https://home.local/` (`shouldInterceptRequest`, solo GET), stesso aspetto della
  home della Main; mutazioni via GET con token (`/api/home/fav?op=add|update|delete|move`), usa `FavoriteEdits`.
- `assets/home/home.html|css|js` — la pagina: `fitHeader()` nasconde meteo/orologio se non c'entrano; dal
  04/12/2026 anche il titolo (`.brand-name`) si ritaglia con ellissi invece di coprire i tasti a destra
  (`.actions` ha `flex-shrink: 0`).
- `car/WideDashboardScreen.kt` — indirizzo base e comandi `about:toggle_...` che la pagina manda alla Wide.

## Novità versione (WhatsNew)
`update/WhatsNew.kt` (stato unico, letto una volta per versione), `ui/WhatsNewDialog.kt` (telefono/Main in auto),
`car/WideWhatsNewScreen.kt` (Wide), testi in `assets/whatsnew/<versione>/<lingua>.txt`.
