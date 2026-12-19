# Fotogrammi di `assets/demo.gif`

I PNG di questa cartella (1280×720, in ordine di nome) sono i fotogrammi della GIF del README. Per aggiornarla: sostituire o
aggiungere i PNG (il numero davanti al nome è l'ordine) e lanciare `./make-gif.sh` (serve `ffmpeg`; di serie 2,4 s per
fotogramma e 820 px di larghezza, la più grande che GitHub mostra). Lo script riscrive `../demo.gif`.

| File | Cosa mostra |
|---|---|
| `01-aa-launcher.png` | Il launcher di Android Auto: **CarWeb** e **CarWebWide** insieme |
| `02-main-home.png` | CarWeb (la Main) con ora, data e meteo nella home, e a destra CarWebWide con la TV |
| `03-wide-home.png` | La home di CarWebWide a tutto schermo, con ora, data e meteo |
| `04-radio-playing.png` | La Radio con una stazione che suona (brano e copertina) e il player di Android Auto collegato alla pagina |
| `05-tv.png` | La TV: canali IPTV della lingua, ricerca, categorie |
| `06-podcast.png` | I Podcast: classifica, ricerca, −15 / +30 |
| `07-youtube.png` | YouTube nella Wide, con il dock |
| `08-voice.png` | Il comando vocale in ascolto, con i suggerimenti |
| `09-phone-desktop-wide.png` | Il desktop del telefono (il launcher) sullo schermo dell'auto, nella Wide |
| `10-phone-chrome-wide.png` | Chrome del telefono a tutto schermo sull'auto (l'avatar Google è coperto da un cerchio) |
| `11-phone-desktop-main.png` | Il desktop del telefono nella Main, con la sua barra a sinistra, e a destra la Wide |
| `12-settings.png` | Le Impostazioni (pagina unica per Main e Wide) |
| `13-direct-home.png` | Modalità diretta su un'auto vera: la home di CarWeb accanto ad Android Auto |
| `14-direct-android-auto.png` | Android Auto dentro CarWeb (posizione sulla mappa sfocata) |
| `15-direct-phone-app.png` | YouTube accanto all'app Maps del telefono (profilo e luoghi salvati sfocati) |

## Come sono stati fatti (28/11/2026)

- Finestra del Desktop Head Unit di Google (`desktop-head-unit -c wide.ini`, 1280×720) collegata a un emulatore Pixel 9 (Android 15)
  con Android Auto 18 e la build 2.9 con le novità della versione 3; ritaglio della sola finestra del DHU.
- Le app del telefono sullo schermo dell'auto (09, 10, 11) hanno bisogno di Shizuku attivo.
- Niente account, avatar, nomi o numeri personali nei fotogrammi: controllarli uno per uno prima di aggiungerne.
- I fotogrammi non usati (dashboard e menu rotondo sul telefono, l'elenco delle «Altre App») non sono qui.
- I fotogrammi 13–15 (19/12/2026) sono schermate dell'utente dalla modalità diretta (3.2.2), su fondo pieno fino a 1280×720.
