# CarWeb Media (TV, Radio, Podcast, lettore locale, IPTV)

Codice Kotlin relativo a `browser/src/main/java/com/fcaronte/aabrowser/`, pagine web relative a
`browser/src/main/assets/player/`. Tutte le pagine girano su `https://player.local/...`, servite da
`shouldInterceptRequest` (mai richieste vere di rete); i dati sensibili (indirizzi, password) restano nell'app, la
pagina riceve solo id e nomi, con un token nell'HTML che solo le pagine dell'app hanno.

## Lettore locale (file audio/video del telefono)
- `pages/LocalPlayer.kt` (+ `pages/RangeSupport.kt` per i range HTTP) — serve `assets/player/index.html|js|css`,
  elenco file, riproduzione, code separate audio/video.
- `player/LastFileSelection.kt` — ultima cartella scelta col selettore di file.

## TV
- `player/IptvApi.kt` — API della pagina `tv.html`.
- `player/IptvLibrary.kt` — legge le liste (M3U/Xtream), tiene canali/gruppi in memoria.
- `player/IptvProxy.kt` — tramite degli stream (CORS, credenziali Xtream nell'URL: restano qui).
- `player/IptvHeaders.kt` — header richiesti dalle liste (`#EXTVLCOPT`, `#EXTHTTP`, `#KODIPROP`, `url|User-Agent=`).
- `player/IptvSources.kt` — tutte le liste di TV/Radio/Podcast, salvate fuori dal backup.
- `assets/player/tv.html|js|css` — pagina (strip canali a schermo intero, `.zap-strip`); `assets/player/recover.js`
  (`AABRecover`, ripresa automatica solo se non ha messo pausa l'utente).

## Radio
- `player/RadioApi.kt` — Radio Browser + liste utente.
- `assets/player/radio.html|js|css` — pagina (effetti visivi `effects.js`, proxy per gli effetti Web Audio).
- `browser/src/main/assets/player/track-parser.js` (test `node --test browser/src/test/js/`) — titolo brano in onda
  dallo stream (metadati Icecast).

## Podcast
- `player/PodcastApi.kt` — classifica/ricerca Apple, feed utente.
- `player/PodcastFeed.kt` — lettura SAX dei feed RSS/OPML (limite episodi/MB).
- `assets/player/podcast.html|js|css|podcast-progress.js`.

## Comune alle quattro pagine (Media/TV/Radio/Podcast)
- `assets/player/lists.js` — menu liste, apre le Impostazioni sul telefono.
- `player/MediaPages.kt` + `assets/player/store.js` — stato salvato (preferiti, seguiti, punto d'ascolto), nel
  backup di Google.
- `player/MediaVoice.kt` — comandi vocali verso queste pagine (mai parametri nell'indirizzo).
- `player/MediaMatcher.kt` — trova canale/stazione/file per nome (voce o ricerca scritta).
- Nav identica nelle 4 pagine: `pages-nav.test.js` fallisce se le 4 copie divergono.
- `assets/player/lyrics.js` — testi da LRCLIB.

## Altre pagine CarWeb Media
- `pages/AppsApi.kt` → `apps.html|js|css|svg` — "Altre App" (vedi `docs/index/virtual-apps-shizuku.md`).
- `phone/PhoneApi.kt` → `phone.html|js|css|svg` — vedi `docs/index/phone-voice.md`.
- `pages/TouchTestApi.kt` → `touchtest.html|js|css` — sonda tocchi Wide, solo debug.
- `player/SharedMedia.kt` → `shared.html` — foto/video/audio condivisi dal telefono.

## Lettore (libreria)
`assets/player/lib/` — hls.js (full build, mai la light: serve per le tracce audio separate), mpegts.js.
- Guida TV (in onda e successivo): `player/TvGuide.kt` (XMLTV della lista — `Source.epg` o `url-tvg` — e di free-epg.de, test `TvGuideTest`), `/api/tv/epg` in `player/IptvApi.kt`, resa in `assets/player/tv.js`.
- Finestrella (PiP) sul telefono: `ui/PhonePip.kt`, `enterPip` in `ui/BrowserBridge.kt`, tasti in `assets/player/video-zoom.js` e `assets/scripts/video-fit.js`.
- Cockpit per TV, video dei file e video condivisi: `cockpit/CockpitMedia.kt`, `assets/player/cockpit.html` (`/cockpit`), `sendMediaToCockpit` in `web/PageBridge.kt`.
- Video condiviso delle pagine: barra in `assets/player/video-zoom.js` + `video-zoom.css` (TV, Media, `shared.html`); collegamento degli stream in `assets/player/stream.js` (TV e `cockpit.html`).

## Stato recente (01/01/2027)

- **3.5 ExoPlayer e YouTube beta**: motore IPTV Automatico/WebView/ExoPlayer (Media3 1.11.2) con sync A/V da -1000 a +1000 ms (`AudioDelayProcessor`), fila canali nativa e boost audio con `LoudnessEnhancer`. YouTube beta passa a ExoPlayer in fullscreen con flussi di NewPipeExtractor 0.27.3, mantiene velocità e traccia audio scelta nel sito e si chiude se la pagina cambia. Provato solo dai log dell’utente; YouTube beta e boost in ExoPlayer non sono provati su dispositivo, il player IPTV nativo si ferma in background nella Main.
