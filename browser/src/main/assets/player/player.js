/*
 * CarWeb Media, il lettore locale di AABrowser.
 *
 * I file arrivano dall'app (LocalPlayer su https://player.local/): cartella scelta sul telefono, richieste Range
 * per spostarsi nel brano, tag e copertina. La Media Session (titolo, copertina, avanti/indietro) collega la pagina
 * al player di Android Auto tramite gli script che l'app inietta in ogni pagina.
 *
 * Audio e video hanno code separate (schede): avanti, indietro, casuale e ripeti restano sempre nella coda del
 * file in riproduzione, così dopo una canzone non parte un video e viceversa.
 *
 * Opzioni (salvate nella pagina): dissolvenza tra i brani audio ed effetti animati sulla copertina.
 */
(function () {
    'use strict';

    const config = window.AAB_PLAYER || { token: '', strings: {} };
    const text = (key, fallback) => (config.strings && config.strings[key]) || fallback;
    const withToken = (path) => path + (path.indexOf('?') >= 0 ? '&' : '?') + 't=' + encodeURIComponent(config.token);

    const byId = (id) => document.getElementById(id);
    const media = byId('media');
    const seek = byId('seek');
    const list = byId('tracks');

    const STATE_KEY = 'aabPlayerState';
    // Lo stato (preferiti, ordine, punto d'ascolto, opzioni) sta anche nell'app, che lo mette nei backup (store.js)
    const store = window.AABPageStore('media', STATE_KEY, config);
    const CROSSFADE_CHOICES = [0, 3, 6, 10];
    const EFFECT_CHOICES = ['off', 'bars', 'wave', 'circle'];
    const state = Object.assign(
        { shuffle: false, repeat: 'all', lastId: null, lastTime: 0, crossfade: 0, effect: 'off', sort: 'folder', favorites: [] },
        readState());
    const collator = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });

    let lists = { audio: [], video: [] };   // file della cartella, già ordinati
    let viewKind = 'audio';                 // scheda mostrata
    let queueKind = 'audio';                // scheda della coda in riproduzione
    let order = [];      // indici di lists[queueKind] nell'ordine di riproduzione
    let position = -1;   // posizione in order del brano corrente
    let current = null;
    let currentLyricsInfo = null;
    let lyricsController = null;
    let queueSubset = null;     // indici della coda quando è il risultato di una ricerca, altrimenti tutti
    let filterIds = null;       // ricerca nell'elenco: i file trovati
    let viewFav = false;        // elenco dei preferiti (nell'ordine scelto a mano) invece di tutti i file
    let queueIsFav = false;     // la coda in riproduzione è quella dei preferiti
    const ARTISTS_KEY = 'aabArtists';
    const SORTS = ['folder', 'name', 'artist', 'added'];
    let artists = (() => {
        try {
            return JSON.parse(localStorage.getItem(ARTISTS_KEY)) || {};
        } catch (e) {
            return {};
        }
    })();
    let pendingSeek = 0;
    let isSeeking = false;
    let lastStateSave = 0;
    let consecutiveErrors = 0;
    let lastSourceChange = 0;

    function readState() {
        try {
            return store.read() || {};
        } catch (e) {
            return {};
        }
    }

    function saveState() {
        try {
            store.write(state);
        } catch (e) {}
    }

    function formatTime(seconds) {
        if (!isFinite(seconds) || seconds < 0) return '0:00';
        const total = Math.floor(seconds);
        const hours = Math.floor(total / 3600);
        const minutes = Math.floor((total % 3600) / 60);
        const secs = String(total % 60).padStart(2, '0');
        return hours > 0 ? hours + ':' + String(minutes).padStart(2, '0') + ':' + secs : minutes + ':' + secs;
    }

    function showMessage(message) {
        const box = byId('message');
        box.textContent = message || '';
        box.hidden = !message;
    }

    // --- Cartella e coda ---

    async function loadLibrary(keepCurrent) {
        showMessage(text('loading', 'Loading…'));
        let data;
        try {
            const response = await fetch(withToken('/api/library'), { cache: 'no-store' });
            // Token di un avvio precedente dell'app: ricaricando la pagina ne arriva uno nuovo
            if (response.status === 403) {
                location.reload();
                return;
            }
            data = await response.json();
        } catch (e) {
            showMessage(text('emptyFolder', 'No audio or video files in this folder.'));
            return;
        }

        const previousId = keepCurrent && current ? current.id : state.lastId;
        queueSubset = null;
        filterIds = null;
        byId('search').value = '';
        const all = (data.tracks || []).sort((a, b) =>
            collator.compare(a.folder, b.folder) || collator.compare(a.name, b.name));
        lists = {
            audio: all.filter((track) => kindOf(track) === 'audio'),
            video: all.filter((track) => kindOf(track) === 'video')
        };
        queueIsFav = false;
        sortLists();
        // Per autore servono i tag: quelli non ancora letti si leggono dopo e l'elenco si riordina
        if (state.sort === 'artist') setTimeout(() => resort(), 0);

        // Si riparte dalla coda dell'ultimo file (all'avvio anche dalla sua scheda); se non c'è più, da una non vuota
        const previous = all.find((track) => track.id === previousId) || null;
        if (previous) {
            queueKind = kindOf(previous);
            if (!keepCurrent) viewKind = queueKind;
        } else {
            queueKind = lists[viewKind].length > 0 ? viewKind : otherKind(viewKind);
            viewKind = queueKind;
        }
        if (lists[viewKind].length === 0) viewKind = otherKind(viewKind);
        renderTabs();
        renderList();

        if (!data.folder) {
            showMessage(text('noFolder', 'No folder yet: choose one on the phone.'));
            return;
        }
        if (all.length === 0) {
            showMessage(text('emptyFolder', 'No audio or video files in this folder.'));
            return;
        }
        showMessage('');

        const index = previous ? lists[queueKind].indexOf(previous) : -1;
        // Cartella riletta mentre suona un brano che c'è ancora: si continua senza interruzioni
        if (keepCurrent && current && index >= 0) {
            current = previous;
            buildOrder(index);
            highlight();
            return;
        }
        buildOrder(index >= 0 ? index : 0);
        select(order[position], index >= 0 ? state.lastTime : 0, false);
    }

    function kindOf(track) {
        return track && track.kind === 'video' ? 'video' : 'audio';
    }

    function otherKind(kind) {
        return kind === 'video' ? 'audio' : 'video';
    }

    function buildOrder(startIndex) {
        const start = Math.max(0, startIndex);
        order = queueSubset ? queueSubset.slice() : lists[queueKind].map((_, index) => index);
        if (state.shuffle && order.length > 1) {
            for (let i = order.length - 1; i > 0; i--) {
                const j = Math.floor(Math.random() * (i + 1));
                const swap = order[i];
                order[i] = order[j];
                order[j] = swap;
            }
            // Il brano di partenza resta il primo della coda casuale
            const at = order.indexOf(start);
            if (at > 0) {
                order.splice(at, 1);
                order.unshift(start);
            }
            position = 0;
        } else {
            position = Math.max(0, order.indexOf(start));
        }
    }

    function renderTabs() {
        byId('tabs').hidden = !(lists.audio.length > 0 && lists.video.length > 0);
        [['audio', byId('tabAudio'), 'Audio'], ['video', byId('tabVideo'), 'Video']].forEach(([kind, tab, fallback]) => {
            tab.textContent = text(kind, fallback);
            tab.dataset.count = String(lists[kind].length);
            tab.classList.toggle('active', kind === viewKind);
        });
    }

    // Cambiare scheda mostra solo l'altro elenco: la coda in riproduzione cambia toccando un file
    function showKind(kind) {
        if (kind === viewKind) return;
        viewKind = kind;
        renderTabs();
        renderList();
        byId('listPanel').scrollTop = 0;
        highlight();
    }

    // --- Ordine dell'elenco ---

    function sortLists() {
        const by = SORTS.indexOf(state.sort) >= 0 ? state.sort : 'folder';
        const byName = (a, b) => collator.compare(a.name, b.name);
        const compare = {
            folder: (a, b) => collator.compare(a.folder, b.folder) || byName(a, b),
            name: byName,
            // Senza autore (video o tag mancanti) in fondo
            artist: (a, b) => {
                const x = artists[a.id];
                const y = artists[b.id];
                if (!x !== !y) return x ? -1 : 1;
                return (x && y ? collator.compare(x, y) : 0) || byName(a, b);
            },
            // Prima i più recenti
            added: (a, b) => (b.added || 0) - (a.added || 0) || byName(a, b)
        }[by];
        lists.audio.sort(compare);
        lists.video.sort(compare);
    }

    // Autori dei brani audio dai tag (come li legge l'app), tre alla volta, ricordati nel localStorage
    async function fetchArtists() {
        const missing = lists.audio.filter((track) => !(track.id in artists));
        if (!missing.length) return;
        showMessage(text('readingArtists', 'Reading the artists…'));
        let cursor = 0;
        const worker = async () => {
            while (cursor < missing.length) {
                const track = missing[cursor++];
                try {
                    const response = await fetch(withToken('/api/tags/' + track.id), { cache: 'no-store' });
                    const tags = response.ok ? await response.json() : {};
                    artists[track.id] = tags.artist || '';
                } catch (e) {
                    artists[track.id] = '';
                }
            }
        };
        await Promise.all([worker(), worker(), worker()]);
        try {
            localStorage.setItem(ARTISTS_KEY, JSON.stringify(artists));
        } catch (e) {}
        showMessage('');
    }

    // Riordina senza interrompere: la coda segue lo stesso brano e la stessa ricerca
    async function resort() {
        if (state.sort === 'artist') await fetchArtists();
        const subsetIds = queueSubset ? new Set(queueSubset.map((i) => (lists[queueKind][i] || {}).id)) : null;
        sortLists();
        if (subsetIds && !queueIsFav) queueSubset = indicesIn(queueKind, subsetIds);
        if (current && !queueIsFav && lists[queueKind].indexOf(current) >= 0) buildOrder(lists[queueKind].indexOf(current));
        renderList();
        highlight();
    }

    // --- Preferiti ---

    const isFav = (id) => state.favorites.indexOf(id) >= 0;

    // Indici dei preferiti di una scheda, nell'ordine scelto a mano
    function favoriteIndices(kind) {
        return state.favorites.map((id) => lists[kind].findIndex((track) => track.id === id)).filter((i) => i >= 0);
    }

    function toggleFavorite(id) {
        const at = state.favorites.indexOf(id);
        if (at >= 0) state.favorites.splice(at, 1);
        else state.favorites.push(id);
        saveState();
        renderList();
        highlight();
    }

    function moveFavorite(id, delta) {
        // Si muove fra i preferiti visibili (quelli della scheda), saltando gli altri
        const visible = favoriteIndices(viewKind).map((i) => lists[viewKind][i].id);
        const at = visible.indexOf(id);
        const target = visible[at + delta];
        if (at < 0 || !target) return;
        const a = state.favorites.indexOf(id);
        const b = state.favorites.indexOf(target);
        state.favorites[a] = target;
        state.favorites[b] = id;
        saveState();
        // Se è la coda in ascolto, il brano dopo segue il nuovo ordine
        if (queueIsFav && queueKind === viewKind && current) {
            queueSubset = favoriteIndices(queueKind);
            buildOrder(lists[queueKind].indexOf(current));
        }
        renderList();
        highlight();
    }

    function renderList() {
        list.textContent = '';
        const fragment = document.createDocumentFragment();
        const shown = (viewFav ? favoriteIndices(viewKind) : lists[viewKind].map((_, index) => index))
            .filter((index) => !filterIds || filterIds.has(lists[viewKind][index].id));
        const iconButton = (action, label, glyph, on, disabled) => {
            const button = document.createElement('button');
            button.className = 'track-button' + (on ? ' on' : '');
            button.dataset.action = action;
            button.setAttribute('aria-label', label);
            button.textContent = glyph;
            button.disabled = !!disabled;
            return button;
        };
        shown.forEach((index, row) => {
            const track = lists[viewKind][index];
            const item = document.createElement('li');
            item.dataset.index = String(index);
            const box = document.createElement('div');
            box.className = 'track-text';
            const name = document.createElement('div');
            name.className = 'track-name';
            name.textContent = track.name;
            box.appendChild(name);
            if (track.folder) {
                const folder = document.createElement('div');
                folder.className = 'track-folder';
                folder.textContent = track.folder;
                box.appendChild(folder);
            }
            item.appendChild(box);
            if (viewFav) {
                item.appendChild(iconButton('up', text('moveUp', 'Move up'), '▲', false, row === 0));
                item.appendChild(iconButton('down', text('moveDown', 'Move down'), '▼', false, row === shown.length - 1));
            }
            const fav = isFav(track.id);
            item.appendChild(iconButton('fav', text(fav ? 'favoriteRemove' : 'favoriteAdd', 'Favorite'), fav ? '★' : '☆', fav));
            fragment.appendChild(item);
        });
        list.appendChild(fragment);
        byId('favoritesToggle').classList.toggle('active', viewFav);
        byId('favoritesToggle').setAttribute('aria-pressed', String(viewFav));
        byId('sortButton').hidden = viewFav;
        if (viewFav) showMessage(shown.length ? '' : text('noFavorites', 'No favorites yet'));
    }

    function highlight() {
        list.querySelectorAll('li.current').forEach((item) => item.classList.remove('current'));
        const index = current ? lists[viewKind].indexOf(current) : -1;
        if (index < 0) return;
        const item = list.querySelector('li[data-index="' + index + '"]');
        if (item) {
            item.classList.add('current');
            item.scrollIntoView({ block: 'nearest' });
        }
    }

    // --- Riproduzione ---

    // fadingIn = brano che entra in dissolvenza: il precedente sta ancora sfumando sull'altro lettore
    function select(index, startTime, autoplay, fadingIn) {
        const track = lists[queueKind][index];
        if (!track) return;
        if (!fadingIn) stopFade();
        current = track;
        state.lastId = track.id;
        state.lastTime = startTime || 0;
        saveState();

        pendingSeek = startTime > 0 ? startTime : 0;
        fadePrepared = false;
        lastSourceChange = Date.now();
        document.body.classList.toggle('video-mode', kindOf(track) === 'video');
        media.src = withToken('/media/' + track.id);
        seek.value = '0';
        byId('currentTime').textContent = formatTime(pendingSeek);
        byId('totalTime').textContent = '0:00';
        showTrack(track, null);
        loadTags(track);
        highlight();
        updateEffects();
        if (autoplay) start();
    }

    function start() {
        if (!current) return;
        const attempt = media.play();
        if (attempt && attempt.catch) attempt.catch(() => {});
    }

    function next(automatic, fadingIn) {
        if (order.length === 0) return;
        if (automatic && state.repeat === 'one') {
            media.currentTime = 0;
            start();
            return;
        }
        let nextPosition = position + 1;
        if (nextPosition >= order.length) {
            // Fine della coda: si ricomincia solo con "ripeti tutto" (o se è l'utente a chiedere il successivo)
            if (automatic && state.repeat === 'off') {
                media.pause();
                return;
            }
            nextPosition = 0;
        }
        position = nextPosition;
        select(order[position], 0, true, fadingIn);
    }

    function previous() {
        if (order.length === 0) return;
        stopFade();
        // Come i lettori musicali: dopo i primi secondi "indietro" riparte dall'inizio del brano
        if (media.currentTime > 3) {
            media.currentTime = 0;
            return;
        }
        position = position > 0 ? position - 1 : order.length - 1;
        select(order[position], 0, true);
    }

    async function loadTags(track) {
        let tags = {};
        try {
            const response = await fetch(withToken('/api/tags/' + track.id), { cache: 'no-store' });
            if (response.ok) tags = await response.json();
        } catch (e) {}
        // Nel frattempo è iniziato un altro brano
        if (current !== track) return;
        showTrack(track, tags);
    }

    function showTrack(track, tags) {
        const title = (tags && tags.title) || track.name;
        const artist = (tags && tags.artist) || '';
        const taggedAlbum = (tags && tags.album) || '';
        const album = taggedAlbum || track.folder || '';
        const artUrl = tags && tags.hasArt ? withToken('/api/art/' + track.id) : '';

        currentLyricsInfo = { title, artist, album: taggedAlbum };
        // Letti i tag del brano nuovo: se il pannello dei testi è aperto si aggiorna
        if (tags && lyricsController) lyricsController.trackChanged();
        byId('lyricsButton').hidden = kindOf(track) !== 'audio' || !title;
        byId('title').textContent = title;
        byId('subtitle').textContent = [artist, album].filter(Boolean).join(' • ');
        document.title = title;

        const art = byId('art');
        const image = byId('artImage');
        if (artUrl) {
            image.src = artUrl;
            art.classList.add('has-art');
        } else {
            image.removeAttribute('src');
            art.classList.remove('has-art');
        }
        // Video: anteprima finché non parte
        if (artUrl && kindOf(track) === 'video') media.poster = artUrl;
        else media.removeAttribute('poster');

        if ('mediaSession' in navigator && typeof MediaMetadata === 'function') {
            // Senza copertina, letti i tag, Android Auto mostra la nota di CarWeb Media (cover.png la disegna l'app)
            const artwork = artUrl ? [{ src: artUrl, sizes: '512x512' }]
                : tags ? [{ src: 'cover.png', sizes: '512x512' }] : [];
            try {
                navigator.mediaSession.metadata = new MediaMetadata({
                    title: title,
                    artist: artist || album,
                    album: album,
                    artwork: artwork
                });
            } catch (e) {}
        }
    }

    function updateToggles() {
        byId('shuffle').classList.toggle('active', state.shuffle);
        const repeat = byId('repeat');
        repeat.classList.toggle('active', state.repeat !== 'off');
        repeat.classList.toggle('one', state.repeat === 'one');
    }

    // --- Dissolvenza tra i brani audio ---
    //
    // Negli ultimi secondi il brano che finisce passa a un secondo lettore, fuori dalla pagina, e sfuma; #media
    // parte subito col successivo e cresce. Gli script dell'app e Android Auto vedono solo #media: per loro è un
    // normale cambio brano. Il secondo lettore va "sbloccato" con un tocco (la WebView fa partire l'audio solo dopo
    // un gesto dell'utente), poi può partire da solo.

    const FADE_MIN_VOLUME = 0.02;   // mai 0: un media muto non conta come riproduzione per gli script dell'app
    const fadeDeck = new Audio();
    fadeDeck.preload = 'auto';
    let fadeDeckUnlocked = false;
    let fadePrepared = false;
    let fadeFailedSrc = '';
    let fading = null;

    function crossfadeSeconds() {
        if (!state.crossfade || kindOf(current) !== 'audio' || state.repeat === 'one') return 0;
        // Brani brevi: niente dissolvenza, ne resterebbe poco
        if (!isFinite(media.duration) || media.duration < state.crossfade * 3) return 0;
        return state.crossfade;
    }

    function hasAutomaticNext() {
        return order.length > 1 && (position + 1 < order.length || state.repeat === 'all');
    }

    function setMainVolume(value) {
        if (gainNode) {
            gainNode.gain.value = value;
            media.volume = 1;
        } else {
            media.volume = value;
        }
    }

    // Qualche secondo prima: il secondo lettore carica lo stesso brano, così poi parte subito
    function prepareFade() {
        if (fadePrepared || !media.currentSrc) return;
        fadePrepared = true;
        fadeDeck.src = media.currentSrc;
        fadeDeck.currentTime = media.currentTime;
    }

    function startFade(seconds) {
        if (fading || !fadeDeckUnlocked || !media.currentSrc) return;
        // Già fallita per questo brano: niente nuovi tentativi a ogni timeupdate (riaprirebbero il file)
        if (fadeFailedSrc === media.currentSrc) return;
        if (fadeDeck.currentSrc !== media.currentSrc) fadeDeck.src = media.currentSrc;
        fadeDeck.currentTime = media.currentTime;
        fadeDeck.volume = 1;
        const fade = { duration: seconds * 1000, startedAt: 0, timer: 0 };
        fading = fade;
        const begin = () => {
            if (fading !== fade) return;
            // Partito un po' in ritardo (caricamento): si riallinea, il tratto è già in memoria
            if (media.currentTime - fadeDeck.currentTime > 0.15) fadeDeck.currentTime = media.currentTime;
            fade.startedAt = performance.now();
            fade.timer = setInterval(stepFade, 50);
            setMainVolume(FADE_MIN_VOLUME);
            next(true, true);
        };
        const failedSrc = media.currentSrc;
        const attempt = fadeDeck.play();
        if (attempt && attempt.then) {
            attempt.then(begin, () => {
                if (fading !== fade) return;
                // Il brano finisce senza dissolvenza, come se fosse spenta
                fading = null;
                fadeFailedSrc = failedSrc;
            });
        } else {
            begin();
        }
    }

    // Potenza costante: il volume complessivo non cala a metà dissolvenza
    function stepFade() {
        if (!fading || !fading.startedAt) return;
        const progress = Math.min(1, (performance.now() - fading.startedAt) / fading.duration);
        fadeDeck.volume = Math.cos(progress * Math.PI / 2);
        setMainVolume(Math.max(FADE_MIN_VOLUME, Math.sin(progress * Math.PI / 2)));
        if (progress >= 1) stopFade();
    }

    function stopFade() {
        if (fading) {
            clearInterval(fading.timer);
            fading = null;
        }
        if (fadeDeck.getAttribute('src')) {
            fadeDeck.pause();
            fadeDeck.removeAttribute('src');
            fadeDeck.load();
        }
        fadePrepared = false;
        setMainVolume(1);
    }

    fadeDeck.addEventListener('ended', stopFade);
    fadeDeck.addEventListener('error', () => {
        if (fading) stopFade();
    });

    // --- Effetti animati sulla copertina (Web Audio) ---
    //
    // Il suono di #media passa da un AudioContext: analizzatore (per gli effetti) e guadagno (per la dissolvenza).
    // Va creato con un tocco dell'utente: un AudioContext creato senza gesto resta sospeso e #media sarebbe muto.

    let audioContext = null;
    let gainNode = null;
    let analyser = null;

    // Il disegno (barre, onda, cerchio) è in effects.js, condiviso con la Radio
    const visual = window.AABEffects.attach({
        canvas: byId('visual'),
        effect: () => state.effect,
        active: effectsActive,
        source: () => (analyser ? { analyser: analyser, sampleRate: audioContext.sampleRate } : null)
    });

    function ensureAudioGraph() {
        if (analyser) return true;
        const Context = window.AudioContext || window.webkitAudioContext;
        if (!Context) return false;
        try {
            const context = new Context();
            const source = context.createMediaElementSource(media);
            const nextAnalyser = context.createAnalyser();
            nextAnalyser.fftSize = 2048;
            nextAnalyser.smoothingTimeConstant = 0.78;
            const gain = context.createGain();
            // Il volume attuale (es. a metà dissolvenza) passa al guadagno
            gain.gain.value = media.volume;
            media.volume = 1;
            source.connect(nextAnalyser);
            nextAnalyser.connect(gain);
            gain.connect(context.destination);
            audioContext = context;
            analyser = nextAnalyser;
            gainNode = gain;
            return true;
        } catch (e) {
            return false;
        }
    }

    function effectsActive() {
        return state.effect !== 'off' && !!analyser && kindOf(current) === 'audio' && !media.paused &&
            document.visibilityState === 'visible';
    }

    function updateEffects() {
        visual.update();
    }

    // --- Opzioni ---

    function renderOptions() {
        byId('optionsTitle').textContent = text('options', 'Options');
        byId('crossfadeLabel').textContent = text('crossfade', 'Crossfade');
        byId('effectsLabel').textContent = text('effects', 'Visual effects');
        renderChoices(byId('crossfadeChoices'),
            CROSSFADE_CHOICES.map((seconds) => [seconds, seconds ? seconds + ' s' : text('off', 'Off')]),
            state.crossfade,
            (seconds) => {
                state.crossfade = seconds;
                if (!seconds) stopFade();
            });
        renderChoices(byId('effectsChoices'),
            EFFECT_CHOICES.map((effect) => [effect, text(effect, effect)]),
            state.effect,
            (effect) => {
                state.effect = effect;
                visual.reset();
                if (effect !== 'off') ensureAudioGraph();
                updateEffects();
            });
    }

    function renderChoices(box, choices, selected, onSelect) {
        box.textContent = '';
        choices.forEach(([value, label]) => {
            const button = document.createElement('button');
            button.className = 'choice' + (value === selected ? ' active' : '');
            button.textContent = label;
            button.addEventListener('click', () => {
                onSelect(value);
                saveState();
                renderOptions();
            });
            box.appendChild(button);
        });
    }

    const optionsSheet = byId('optionsSheet');
    byId('optionsButton').addEventListener('click', () => {
        renderOptions();
        optionsSheet.hidden = false;
    });
    // Tocco fuori dal riquadro: chiude
    optionsSheet.addEventListener('click', (event) => {
        if (event.target === optionsSheet) optionsSheet.hidden = true;
    });

    // Ogni tocco: sblocca il secondo lettore e, se servono gli effetti, crea o riattiva l'AudioContext
    document.addEventListener('click', () => {
        if (!fadeDeckUnlocked) {
            fadeDeckUnlocked = true;
            const attempt = fadeDeck.play();
            if (attempt && attempt.catch) attempt.catch(() => {});
            fadeDeck.pause();
        }
        if (state.effect !== 'off') ensureAudioGraph();
        if (audioContext && audioContext.state === 'suspended') audioContext.resume().catch(() => {});
    }, true);

    document.addEventListener('visibilitychange', updateEffects);

    // --- Eventi del media ---

    media.addEventListener('loadedmetadata', () => {
        if (pendingSeek > 0 && isFinite(media.duration) && pendingSeek < media.duration - 1) {
            media.currentTime = pendingSeek;
        }
        pendingSeek = 0;
        byId('totalTime').textContent = formatTime(media.duration);
    });

    media.addEventListener('timeupdate', () => {
        if (!isSeeking && isFinite(media.duration) && media.duration > 0) {
            seek.value = String(Math.round((media.currentTime / media.duration) * 1000));
            byId('currentTime').textContent = formatTime(media.currentTime);
        }
        const now = Date.now();
        if (now - lastStateSave > 5000) {
            lastStateSave = now;
            state.lastTime = media.currentTime;
            saveState();
        }

        // Dissolvenza: anche da qui, perché con lo schermo spento i timer della pagina rallentano
        stepFade();
        const seconds = crossfadeSeconds();
        if (seconds && !fading && !media.paused && hasAutomaticNext()) {
            const left = media.duration - media.currentTime;
            if (left <= seconds + 3) prepareFade();
            if (left <= seconds) startFade(seconds);
        }
    });

    media.addEventListener('play', () => {
        document.body.classList.add('is-playing');
        updateEffects();
    });

    // Nomi leggibili dei formati audio che il motore del browser del telefono di solito non decodifica (e qualche altro)
    const AUDIO_NAMES = {
        'audio/ac3': 'AC-3', 'audio/eac3': 'E-AC-3', 'audio/eac3-joc': 'E-AC-3 JOC', 'audio/vnd.dts': 'DTS',
        'audio/vnd.dts.hd': 'DTS-HD', 'audio/true-hd': 'TrueHD', 'audio/mp4a-latm': 'AAC', 'audio/mpeg': 'MP3',
        'audio/opus': 'Opus', 'audio/vorbis': 'Vorbis', 'audio/flac': 'FLAC', 'audio/raw': 'PCM', 'audio/amr-wb': 'AMR-WB',
        'audio/3gpp': 'AMR', 'audio/alac': 'ALAC', 'audio/g711-alaw': 'G.711', 'audio/g711-mlaw': 'G.711'
    };

    // Il video parte ma tace: o non ha audio, o è in un formato (AC-3, E-AC-3, DTS: film e registrazioni) che il motore del
    // browser non decodifica e su molti telefoni nemmeno il sistema. Dopo qualche secondo di riproduzione senza audio
    // decodificato (webkitAudioDecodedByteCount, solo di Chromium) si chiede all'app cosa c'è nel file e lo si dice
    let soundCheck = 0;
    function checkSound() {
        clearTimeout(soundCheck);
        const id = current && current.id;
        if (!id || typeof media.webkitAudioDecodedByteCount !== 'number') return;
        soundCheck = setTimeout(async () => {
            if (!current || current.id !== id || media.paused || media.muted || media.volume === 0) return;
            if (media.webkitAudioDecodedByteCount > 0) return;
            try {
                const response = await fetch(withToken('/api/tracks/' + id), { cache: 'no-store' });
                const info = await response.json();
                if (!current || current.id !== id || media.webkitAudioDecodedByteCount > 0 || info.error) return;
                // Formato non decodificabile: si suggerisce di aprire il file con l'app che l'utente usa di solito sul telefono
                // (le Altre App la aprono sullo schermo dell'auto). Senza traccia audio non c'è niente da suggerire
                const message = info.audio
                    ? text('audioUnsupported', 'The sound of this video (%1$s) cannot be played here.')
                        .replace('%1$s', AUDIO_NAMES[info.audio] || info.audio.replace('audio/', '')) +
                        ' ' + text('otherAppsHint', 'Try opening the file with the app you normally use on your phone, from Other Apps.')
                    : text('noAudio', 'This video has no sound track.');
                showMessage(message);
                setTimeout(() => {
                    if (byId('message').textContent === message) showMessage('');
                }, info.audio ? 15000 : 9000);
            } catch (e) {}
        }, 3000);
    }

    media.addEventListener('playing', () => {
        consecutiveErrors = 0;
        checkSound();
    });

    media.addEventListener('pause', () => {
        document.body.classList.remove('is-playing');
        state.lastTime = media.currentTime;
        saveState();
        // Pausa dell'utente (o di Android Auto) durante la dissolvenza: si ferma anche il brano che sfumava
        if (fading && Date.now() - lastSourceChange > 500) stopFade();
        updateEffects();
    });

    media.addEventListener('ended', () => {
        // Finito prima che la dissolvenza partisse davvero: cambio brano normale
        if (fading && !fading.startedAt) stopFade();
        next(true);
    });

    media.addEventListener('error', () => {
        if (!current || !media.getAttribute('src')) return;
        consecutiveErrors++;
        showMessage(text('unplayable', 'This file cannot be played.'));
        // Si passa al successivo, ma non all'infinito se nessun file della coda si riesce a riprodurre
        if (consecutiveErrors < lists[queueKind].length) {
            setTimeout(() => {
                showMessage('');
                next(false);
            }, 1500);
        }
    });

    // Tocco sul video: la barra con zoom, modo dell'immagine e schermo intero (video-zoom.js)
    window.AABVideoZoom.attach({
        stage: byId('stage'),
        video: media,
        strings: config.zoom,
        isVideo: () => kindOf(current) === 'video',
        cockpit: () => (current && kindOf(current) === 'video'
            ? { src: withToken('/media/' + current.id), kind: 'file', title: current.name, seconds: media.currentTime }
            : null),
        cockpitSent: () => media.pause(),
    });

    // --- Comandi ---

    seek.addEventListener('input', () => {
        isSeeking = true;
        if (isFinite(media.duration)) {
            byId('currentTime').textContent = formatTime((Number(seek.value) / 1000) * media.duration);
        }
    });

    seek.addEventListener('change', () => {
        stopFade();
        if (isFinite(media.duration)) media.currentTime = (Number(seek.value) / 1000) * media.duration;
        isSeeking = false;
    });

    byId('playToggle').addEventListener('click', () => {
        if (!current) return;
        if (media.paused) start();
        else media.pause();
    });

    byId('previous').addEventListener('click', previous);
    byId('next').addEventListener('click', () => next(false));

    byId('shuffle').addEventListener('click', () => {
        state.shuffle = !state.shuffle;
        saveState();
        buildOrder(current ? lists[queueKind].indexOf(current) : 0);
        updateToggles();
    });

    byId('repeat').addEventListener('click', () => {
        state.repeat = state.repeat === 'all' ? 'one' : state.repeat === 'one' ? 'off' : 'all';
        saveState();
        updateToggles();
    });

    list.addEventListener('click', (event) => {
        const item = event.target.closest('li');
        if (!item) return;
        const index = Number(item.dataset.index);
        const action = event.target.closest('[data-action]');
        if (action) {
            const id = lists[viewKind][index].id;
            if (action.dataset.action === 'fav') toggleFavorite(id);
            else moveFavorite(id, action.dataset.action === 'up' ? -1 : 1);
            return;
        }
        if (viewKind !== queueKind || filterIds || queueSubset || viewFav || queueIsFav) {
            // File dell'altra scheda, di una ricerca o dei preferiti: la coda diventa quell'elenco (la precedente si ferma qui)
            queueKind = viewKind;
            queueIsFav = viewFav;
            const subset = viewFav ? favoriteIndices(viewKind) : null;
            queueSubset = filterIds ? (subset || lists[viewKind].map((_, i) => i)).filter((i) => filterIds.has(lists[viewKind][i].id)) : subset;
            buildOrder(index);
        } else {
            const inOrder = order.indexOf(index);
            position = inOrder >= 0 ? inOrder : 0;
        }
        select(index, 0, true);
    });

    byId('favoritesToggle').addEventListener('click', () => {
        viewFav = !viewFav;
        if (!viewFav) showMessage('');
        renderList();
        byId('listPanel').scrollTop = 0;
        highlight();
    });

    // Ordine dell'elenco: una scelta fra quattro, ricordata
    const sortSheet = byId('sortSheet');
    function renderSort() {
        byId('sortTitle').textContent = text('sort', 'Sort the list');
        const names = { folder: 'sortFolder', name: 'sortTitle', artist: 'sortArtist', added: 'sortAdded' };
        const box = byId('sortChoices');
        box.textContent = '';
        SORTS.forEach((value) => {
            const button = document.createElement('button');
            button.className = 'choice' + (value === state.sort ? ' active' : '');
            button.textContent = text(names[value], value);
            button.addEventListener('click', () => {
                state.sort = value;
                saveState();
                sortSheet.hidden = true;
                resort();
            });
            box.appendChild(button);
        });
    }
    byId('sortButton').addEventListener('click', () => {
        renderSort();
        sortSheet.hidden = false;
    });
    sortSheet.addEventListener('click', (event) => {
        if (event.target === sortSheet) sortSheet.hidden = true;
    });

    byId('tabAudio').addEventListener('click', () => showKind('audio'));
    byId('tabVideo').addEventListener('click', () => showKind('video'));

    // --- Ricerca nell'elenco e comandi vocali ---

    function indicesIn(kind, ids) {
        const indices = [];
        lists[kind].forEach((track, index) => {
            if (ids.has(track.id)) indices.push(index);
        });
        return indices;
    }

    function findTracks(query) {
        return fetch(withToken('/api/library/find?q=' + encodeURIComponent(query)), { cache: 'no-store' })
            .then((response) => (response.ok ? response.json() : Promise.reject(new Error(String(response.status)))));
    }

    function showFound(matches) {
        filterIds = new Set(matches.map((match) => match.id));
        // Niente in questa scheda ma qualcosa nell'altra: si passa lì
        if (filterIds.size && !indicesIn(viewKind, filterIds).length) viewKind = otherKind(viewKind);
        renderTabs();
        renderList();
        byId('listPanel').scrollTop = 0;
        highlight();
        showMessage(filterIds.size ? '' : text('noResults', 'No files found'));
    }

    function clearFound() {
        if (!filterIds) return;
        filterIds = null;
        renderList();
        highlight();
        showMessage('');
    }

    const searchBox = byId('search');
    let searchTimer = 0;
    let searchToken = 0;
    searchBox.placeholder = text('search', 'Search files');
    searchBox.addEventListener('input', () => {
        clearTimeout(searchTimer);
        const token = ++searchToken;
        searchTimer = setTimeout(async () => {
            const query = searchBox.value.trim();
            if (query.length < 2) {
                clearFound();
                return;
            }
            try {
                const data = await findTracks(query);
                if (token === searchToken) showFound(data.matches || []);
            } catch (e) {}
        }, 350);
    });

    // Un titolo preciso parte subito; un artista o una cartella dal loro primo brano, con solo quelli in coda
    function playFound(matches) {
        const best = lists.audio.concat(lists.video).find((track) => track.id === matches[0].id);
        if (!best) return;
        const kind = kindOf(best);
        queueKind = kind;
        viewKind = kind;
        queueIsFav = false;
        viewFav = false;
        queueSubset = indicesIn(kind, new Set(matches.map((match) => match.id)));
        buildOrder(matches[0].m >= 1000 ? lists[kind].indexOf(best) : queueSubset[0]);
        renderTabs();
        renderList();
        select(order[position], 0, true);
    }

    async function runVoiceSearch(request) {
        const data = await findTracks(request.query);
        const matches = data.matches || [];
        const confident = matches.filter((match) => match.m >= data.confident);
        if (!confident.length && request.fallback) {
            fetch(withToken('/api/voice/fallback'), { cache: 'no-store' }).catch(() => {});
            return;
        }
        clearTimeout(searchTimer);
        ++searchToken;
        searchBox.value = request.query;
        showFound(matches);
        if (request.play && confident.length) playFound(confident);
    }

    async function runVoice(request) {
        if (request.action === 'pause') media.pause();
        else if (request.action === 'next') next(false);
        else if (request.action === 'previous') previous();
        else if (request.query) await runVoiceSearch(request);
        else if ((request.play || request.action === 'play') && media.paused) start();
    }

    // La richiesta la tiene l'app (MediaVoice): la pagina la chiede appena pronta e quando l'app la avvisa
    let libraryReady = Promise.resolve();
    window.aabVoice = async function () {
        await libraryReady;
        try {
            const response = await fetch(withToken('/api/voice?section=media'), { cache: 'no-store' });
            const request = response.ok ? await response.json() : {};
            if (request.query || request.play || request.action) await runVoice(request);
        } catch (e) {
            // Il comando resta senza effetto: la pagina continua come prima
        }
    };

    const pickFolder = byId('pickFolder');
    const folderInput = byId('folderInput');
    pickFolder.textContent = text('chooseFolder', 'Choose folder');
    pickFolder.addEventListener('click', () => folderInput.click());
    // Sul telefono l'app apre il selettore e ricorda la cartella; in auto risponde con l'ultima scelta fatta sul telefono
    folderInput.addEventListener('change', () => {
        folderInput.value = '';
        loadLibrary(true);
    });

    // --- Media Session: comandi del player di Android Auto e delle notifiche ---

    if ('mediaSession' in navigator) {
        const handle = (action, handler) => {
            try {
                navigator.mediaSession.setActionHandler(action, handler);
            } catch (e) {}
        };
        handle('play', start);
        handle('pause', () => media.pause());
        handle('previoustrack', previous);
        handle('nexttrack', () => next(false));
        handle('seekto', (details) => {
            if (details && typeof details.seekTime === 'number') media.currentTime = details.seekTime;
        });
    }

    // Il brano per i testi: dai tag, o dal nome del file se non ne ha ("01 - Artista - Titolo (Official Video)").
    // [exact]: i tag così come sono, con album e durata, sono la prima cosa da provare
    function lyricsTrack() {
        if (!current || kindOf(current) !== 'audio' || !currentLyricsInfo) return null;
        const info = currentLyricsInfo;
        const duration = media.duration;
        return Object.assign(window.AABTrackParser.fromTags(info), {
            duration,
            sync: true,
            exact: info.artist ? { artist: info.artist, title: info.title, album: info.album, duration } : null
        });
    }

    lyricsController = window.createLyricsController(
        byId('lyricsButton'),
        media,
        lyricsTrack,
        config.strings || {},
        config.client || 'CarWeb'
    );

    updateToggles();
    libraryReady = loadLibrary(false);
    window.aabVoice();
})();
