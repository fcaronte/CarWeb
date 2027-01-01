/*
 * TV di CarWeb Media: liste M3U e account Xtream aggiunti nelle Impostazioni dell'app. L'app legge le liste e fa da
 * tramite per gli stream (IptvApi, IptvProxy): qui arrivano solo nomi, gruppi, loghi e indirizzi del tramite.
 * Gruppi, ricerca, preferiti di tutte le liste insieme e ultimo canale (salvati nella pagina); HLS con hls.js, MPEG-TS con mpegts.js, il resto
 * direttamente nel video. Sul player di Android Auto ⏮ ⏭ cambiano canale (Media Session).
 */
(function () {
    'use strict';

    const config = window.AAB_TV || { token: '', strings: {}, sources: [] };
    const S = config.strings;
    const STORE_KEY = 'aabTvState';
    // Lo stato sta anche nell'app, che lo mette nei backup (store.js)
    const store = window.AABPageStore('tv', STORE_KEY, config);
    const ROW = 56; // altezza di una riga della lista (tv.css)

    const byId = (id) => document.getElementById(id);
    const media = byId('media');
    const searchInput = byId('search');
    const groupsBox = byId('groups');
    const channelsBox = byId('channels');
    const space = byId('channelsSpace');
    const message = byId('message');
    // Il pannello del cambio canale a schermo intero (tv.html): la fila dei canali e lo stesso messaggio della pagina
    const zapStrip = byId('zapStrip');
    const zapStatus = byId('zapStatus');
    const zapFollowing = byId('zapNext2');

    // { source, group (indice o 'fav'), last: canale con la sua lista (s), favs: [canali, ognuno con la sua lista (s)] }
    const state = readState();
    // Fino alla 2.6 i preferiti erano per lista ({ lista: [canali] }): ora sono insieme, ognuno con la sua lista
    if (state.favorites && !state.favs) {
        state.favs = [];
        Object.keys(state.favorites).forEach((source) => {
            (state.favorites[source] || []).forEach((channel) => {
                if (!state.favs.some((favorite) => favorite.s === source && favorite.k === channel.k)) {
                    state.favs.push(Object.assign({}, channel, { s: source }));
                }
            });
        });
        delete state.favorites;
        saveState();
    }
    let groups = [];
    let items = []; // canali mostrati: un gruppo, la ricerca o i preferiti
    let zapStart = null; // dove comincia la fila dei canali a schermo intero dopo uno scorrimento a pagine; null = segue il canale in onda
    let current = null; // { s, k, n, l, g }
    let hls = null;
    let ts = null;
    let retried = false;
    let loadToken = 0; // le risposte arrivate dopo un altro clic si scartano
    let playToken = 0;
    const rows = new Map();

    function readState() {
        return store.read() || {};
    }

    function saveState() {
        store.write(state);
    }

    function request(path, params) {
        const query = new URLSearchParams(Object.assign({}, params, { t: config.token }));
        return fetch(path + '?' + query).then((response) => {
            // App riavviata: la pagina si ricarica per avere il token nuovo
            if (response.status === 403) {
                location.reload();
                throw new Error('token');
            }
            return response.ok ? response.json() : Promise.reject(new Error(String(response.status)));
        });
    }

    function api(path, params) {
        return request('/api/tv/' + path, Object.assign({ source: state.source || '' }, params));
    }

    function showMessage(text) {
        message.textContent = text || '';
        message.hidden = !text;
        notice = text || '';
        paintZapStatus();
    }

    // A schermo intero quello sotto il riquadro non si vede: il pannello del cambio canale ripete il messaggio, e la guida
    // del canale in onda (programma di adesso e quello dopo)
    function paintZapStatus() {
        const item = current && guideOf(current);
        ticker(zapStatus, notice || (item ? nowText(item) : ''));
        ticker(zapFollowing, item && item.n ? nextText(item) : '');
    }

    // Una scritta più lunga del suo spazio scorre avanti e indietro. La stessa scritta nello stesso spazio non ricomincia
    function ticker(element, text) {
        const size = text + '|' + element.clientWidth;
        if (element.dataset.ticker === size) return;
        element.textContent = '';
        element.classList.remove('scrolls');
        element.dataset.ticker = size;
        if (!text) return; // vuoto davvero: le regole :empty lo nascondono
        const inner = document.createElement('span');
        inner.textContent = text;
        element.appendChild(inner);
        element.dataset.ticker = text + '|' + element.clientWidth;
        const extra = inner.offsetWidth - element.clientWidth;
        if (!element.clientWidth || extra <= 1) return;
        const rtl = getComputedStyle(element).direction === 'rtl';
        element.style.setProperty('--ticker-shift', (rtl ? extra : -extra) + 'px');
        // 30 px al secondo, più le soste alle due estremità (il 30 % del giro, keyframes in tv.css)
        element.style.setProperty('--ticker-time', Math.max(4, extra / 30 / 0.7) + 's');
        element.classList.add('scrolls');
    }

    // ------------------------------------------------------------------
    // Guida TV: programma in onda e successivo dei canali in vista, chiesti all'app
    // ------------------------------------------------------------------

    const guide = new Map(); // «lista|canale» -> { at: quando è stato chiesto, item: il programma o null }
    const GUIDE_MS = 60000;
    let guideRetry = null;
    let notice = '';
    const clock = new Intl.DateTimeFormat(config.locale, { hour: '2-digit', minute: '2-digit' });

    function guideOf(channel) {
        const entry = guide.get(sourceOf(channel) + '|' + channel.k);
        const item = entry && entry.item;
        return item && Date.now() < item.e ? item : null;
    }

    function nowText(item) {
        return clock.format(item.s) + ' – ' + clock.format(item.e) + ' · ' + item.t;
    }

    function nextText(item) {
        return S.guideNext + ' ' + clock.format(item.ns) + ' · ' + item.n;
    }

    function paintGuide() {
        const item = current && guideOf(current);
        ticker(byId('guideNow'), item ? nowText(item) : '');
        ticker(byId('guideNext'), item && item.n ? nextText(item) : '');
        paintZapStatus();
    }

    function loadGuide(channels) {
        const wanted = new Map(); // lista -> canali da chiedere
        channels.forEach((channel) => {
            const source = sourceOf(channel);
            const key = source + '|' + channel.k;
            const entry = guide.get(key);
            if (entry && Date.now() - entry.at < GUIDE_MS && (!entry.item || Date.now() < entry.item.e)) return;
            guide.set(key, { at: Date.now(), item: entry ? entry.item : null });
            if (!wanted.has(source)) wanted.set(source, []);
            wanted.get(source).push(channel.k);
        });
        wanted.forEach((keys, source) => {
            request('/api/tv/epg', { source, ch: keys.join(',') }).then((data) => {
                if (data.state === 'loading') {
                    // La guida si sta scaricando: si richiede tra poco
                    keys.forEach((k) => guide.delete(source + '|' + k));
                    clearTimeout(guideRetry);
                    guideRetry = setTimeout(refreshGuide, 3000);
                    return;
                }
                keys.forEach((k) => guide.set(source + '|' + k, { at: Date.now(), item: (data.items && data.items[k]) || null }));
                paintGuide();
                if (byId('stage').classList.contains('bar-shown')) renderZap();
            }).catch(() => {});
        });
    }

    function refreshGuide() {
        paintGuide();
        if (current) loadGuide([current]);
        if (byId('stage').classList.contains('bar-shown')) renderZap();
    }

    setInterval(refreshGuide, GUIDE_MS);

    // ------------------------------------------------------------------
    // Liste e gruppi
    // ------------------------------------------------------------------

    const picker = window.createSourcePicker(byId('source'), {
        section: 'tv',
        sources: config.sources,
        addLabel: S.addList,
        phoneOnlyText: S.addOnPhone,
        messageBox: message,
        onChange: (id) => {
            state.group = undefined;
            selectSource(id, false);
        }
    });

    // Avvisata dall'app quando le liste cambiano nelle Impostazioni: il canale in onda continua
    window.aabSourcesChanged = function () {
        request('/api/tv/sources').then((data) => picker.update(data.sources)).catch(() => {});
    };

    function selectSource(id, refresh) {
        state.source = id;
        saveState();
        picker.select(id);
        groupsBox.textContent = '';
        setItems([]);
        showMessage(S.loading);
        const token = ++loadToken;
        return api('groups', refresh ? { refresh: '1' } : {}).then((data) => {
            if (token !== loadToken) return null;
            groups = data.groups;
            showMessage('');
            renderGroups();
            if (state.group === 'fav' && favorites().length) {
                showFavorites();
                return null;
            }
            const known = groups.some((group) => group.i === state.group);
            return showGroup(known ? state.group : (groups.length ? groups[0].i : null));
        }).catch(() => {
            if (token === loadToken) showMessage(S.sourceError);
        });
    }

    function renderGroups() {
        groupsBox.textContent = '';
        // I preferiti non sono più un chip tra gli altri: il tasto accanto alla ricerca sta sempre in vista
        groups.forEach((group) => {
            addGroupChip(group.i, (group.name || S.other) + ' · ' + group.count, () => showGroup(group.i));
        });
        markGroup();
    }

    function addGroupChip(key, label, onSelect) {
        const chip = document.createElement('button');
        chip.className = 'group';
        chip.dataset.key = String(key);
        chip.textContent = label;
        chip.addEventListener('click', () => {
            searchInput.value = '';
            onSelect();
        });
        groupsBox.appendChild(chip);
    }

    // Il tasto accanto alla ricerca: i preferiti di tutte le liste; di nuovo, si torna alla categoria di prima
    const favoritesToggle = byId('favoritesToggle');
    favoritesToggle.setAttribute('aria-label', S.favorites);
    favoritesToggle.title = S.favorites;
    let groupBeforeFavorites;
    favoritesToggle.addEventListener('click', () => {
        searchInput.value = '';
        if (state.group === 'fav') {
            const back = groups.some((group) => group.i === groupBeforeFavorites)
                ? groupBeforeFavorites
                : (groups.length ? groups[0].i : null);
            showGroup(back);
        } else {
            groupBeforeFavorites = state.group;
            showFavorites();
        }
    });

    function markGroup() {
        const onFavorites = state.group === 'fav';
        favoritesToggle.classList.toggle('active', onFavorites);
        favoritesToggle.setAttribute('aria-pressed', onFavorites ? 'true' : 'false');
        groupsBox.querySelectorAll('.group').forEach((chip) => {
            chip.classList.toggle('active', chip.dataset.key === String(state.group));
        });
        const active = groupsBox.querySelector('.group.active');
        if (active) active.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    }

    function showGroup(index) {
        if (index === null || index === undefined) {
            setItems([]);
            return null;
        }
        state.group = index;
        saveState();
        markGroup();
        showMessage(S.loading);
        const token = ++loadToken;
        return api('channels', { group: String(index) }).then((data) => {
            if (token !== loadToken) return;
            showMessage('');
            setItems(data.channels);
        }).catch(() => {
            if (token === loadToken) showMessage(S.sourceError);
        });
    }

    function showFavorites() {
        ++loadToken;
        state.group = 'fav';
        saveState();
        markGroup();
        showMessage('');
        showFavoriteItems();
    }

    // Senza preferiti l'elenco vuoto dice cosa fare (solo nella pagina: il pannello del cambio canale ha il suo stato)
    function showFavoriteItems() {
        const list = favorites();
        setItems(list);
        if (list.length) {
            if (message.textContent === S.noFavorites) {
                message.textContent = '';
                message.hidden = true;
            }
        } else if (S.noFavorites) {
            message.textContent = S.noFavorites;
            message.hidden = false;
        }
    }

    let searchTimer = 0;
    searchInput.addEventListener('input', () => {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(() => {
            const query = searchInput.value.trim();
            if (query.length < 2) {
                if (state.group === 'fav') showFavorites();
                else showGroup(state.group);
                return;
            }
            const token = ++loadToken;
            api('channels', { q: query }).then((data) => {
                if (token !== loadToken) return;
                setItems(data.channels);
                showMessage(data.channels.length ? '' : S.noResults);
            }).catch(() => {
                if (token === loadToken) showMessage(S.sourceError);
            });
        }, 350);
    });

    // ------------------------------------------------------------------
    // Lista dei canali: disegna solo le righe visibili
    // ------------------------------------------------------------------

    function setItems(list) {
        items = list || [];
        rows.forEach((row) => row.remove());
        rows.clear();
        space.style.height = (items.length * ROW) + 'px';
        channelsBox.scrollTop = 0;
        drawRows();
        zapStart = null;
        renderZap();
    }

    function drawRows() {
        const top = channelsBox.scrollTop;
        const height = channelsBox.clientHeight || 600;
        const first = Math.max(0, Math.floor(top / ROW) - 8);
        const last = Math.min(items.length, Math.ceil((top + height) / ROW) + 8);
        rows.forEach((row, index) => {
            if (index < first || index >= last) {
                row.remove();
                rows.delete(index);
            }
        });
        for (let index = first; index < last; index++) {
            if (!rows.has(index)) {
                const row = makeRow(items[index], index);
                rows.set(index, row);
                space.appendChild(row);
            }
        }
    }

    function redrawRows() {
        rows.forEach((row) => row.remove());
        rows.clear();
        drawRows();
    }

    function makeRow(channel, index) {
        const row = document.createElement('div');
        row.className = 'channel';
        row.style.top = (index * ROW) + 'px';
        row.dataset.index = String(index);
        if (sameChannel(current, channel)) row.classList.add('current');
        if (channel.l) {
            const logo = document.createElement('img');
            logo.loading = 'lazy';
            logo.referrerPolicy = 'no-referrer';
            logo.addEventListener('error', () => logo.remove());
            logo.src = channel.l;
            row.appendChild(logo);
        }
        const name = document.createElement('span');
        name.className = 'name';
        name.textContent = channel.n;
        row.appendChild(name);
        if (isFavorite(channel)) {
            const star = document.createElement('span');
            star.className = 'star';
            star.textContent = '★';
            row.appendChild(star);
        }
        return row;
    }

    let drawPending = false;
    channelsBox.addEventListener('scroll', () => {
        if (drawPending) return;
        drawPending = true;
        requestAnimationFrame(() => {
            drawPending = false;
            drawRows();
        });
    });
    window.addEventListener('resize', drawRows);

    channelsBox.addEventListener('click', (event) => {
        const row = event.target.closest('.channel');
        const channel = row && items[Number(row.dataset.index)];
        if (channel) play(channel);
    });

    // ------------------------------------------------------------------
    // Preferiti: di tutte le liste insieme, ognuno con la sua lista
    // ------------------------------------------------------------------

    // Un canale è della lista da cui viene (s); quelli dell'elenco mostrato sono della lista scelta
    function sourceOf(channel) {
        return channel.s || state.source;
    }

    function sameChannel(a, b) {
        return !!a && !!b && a.k === b.k && sourceOf(a) === sourceOf(b);
    }

    // Quelli di una lista tolta non si vedono ma restano: tornano se torna la lista (o la lingua dell'app)
    function favorites() {
        return (state.favs || []).filter((favorite) => picker.has(favorite.s));
    }

    function isFavorite(channel) {
        return (state.favs || []).some((favorite) => sameChannel(favorite, channel));
    }

    function updateFavoriteButton() {
        byId('favorite').classList.toggle('active', !!current && isFavorite(current));
    }

    byId('favorite').addEventListener('click', () => {
        if (!current) return;
        const all = state.favs || [];
        state.favs = isFavorite(current)
            ? all.filter((favorite) => !sameChannel(favorite, current))
            : all.concat([{ s: sourceOf(current), k: current.k, n: current.n, l: current.l, g: current.g }]);
        saveState();
        updateFavoriteButton();
        if (state.group === 'fav' && !searchInput.value.trim()) showFavoriteItems();
        else redrawRows();
    });

    // ------------------------------------------------------------------
    // Riproduzione
    // ------------------------------------------------------------------

    function showChannel(channel) {
        byId('title').textContent = channel.n;
        byId('subtitle').textContent = channel.g || '';
        // La fila dei canali si rimette con quello in onda al centro
        zapStart = null;
        renderZap();
        paintGuide();
        loadGuide([channel]);
        const art = byId('art');
        const image = byId('artImage');
        if (channel.l) {
            image.src = channel.l;
            art.classList.add('has-art');
        } else {
            image.removeAttribute('src');
            art.classList.remove('has-art');
        }
        updateFavoriteButton();
        // Nome, gruppo e logo anche sul player di Android Auto
        if ('mediaSession' in navigator && typeof MediaMetadata === 'function') {
            try {
                navigator.mediaSession.metadata = new MediaMetadata({
                    title: channel.n,
                    artist: channel.g || 'TV',
                    album: 'CarWeb TV',
                    artwork: channel.l ? [{ src: channel.l, sizes: '512x512' }] : []
                });
            } catch (_) {
            }
        }
    }

    byId('artImage').addEventListener('error', () => byId('art').classList.remove('has-art'));

    // ------------------------------------------------------------------
    // Ripresa automatica (recover.js): se l'utente non ha messo in pausa, la TV riprova sempre da sola
    // ------------------------------------------------------------------

    const recover = window.AABRecover.create();

    // Il PAUSE_SCRIPT e il PLAY_SCRIPT dell'app (player di Android Auto, volante, voce, un'altra riproduzione che ha preso il
    // player) chiamano questi ganci: una pausa chiesta così è voluta e non si riprende. Come proprietà, perché lo script
    // dell'app può definirli prima o dopo di noi: il suo rimane (nativo), il nostro gli si affianca
    ['aabMarkUserPause', 'aabMarkUserPlay'].forEach((name) => {
        let native = window[name];
        const ours = name === 'aabMarkUserPause' ? () => recover.userPause() : () => recover.userPlay();
        try {
            Object.defineProperty(window, name, {
                configurable: true,
                get: () => function () {
                    ours();
                    if (typeof native === 'function') return native.apply(this, arguments);
                    return undefined;
                },
                set: (fn) => { native = fn; }
            });
        } catch (_) {
        }
    });

    function userPause() {
        silentSince = 0;
        media.muted = false;
        recover.userPause();
        media.pause();
    }

    // Un'altra app del telefono sta suonando (il ponte lo sa; senza ponte: no): non le si toglie l'audio
    function otherAudio(notMine) {
        try {
            // Muto e in riproduzione il nostro stesso flusso conta come audio attivo: lì si guardano solo le altre app
            if (notMine && window.AndroidBridge && typeof window.AndroidBridge.otherAudioPlayingNotMine === 'function') {
                return !!window.AndroidBridge.otherAudioPlayingNotMine();
            }
            return !!(window.AndroidBridge && typeof window.AndroidBridge.otherAudioPlaying === 'function' &&
                window.AndroidBridge.otherAudioPlaying());
        } catch (_) {
            return false;
        }
    }

    // Un canale dal vivo non si può mettere in pausa: se un'altra app prende l'audio (chiamata, dettatura, un video) mentre noi
    // non l'abbiamo chiesto, il flusso continua senza suono e il suono torna quando l'altra ha finito (richiesta di un utente,
    // 21/12/2026: «IPTV si ferma con la dettatura di ChatGPT e con le chiamate»). Se il nostro stesso suono contasse come «altro audio»
    // il suono non tornerebbe mai: dopo SILENT_MAX_MS si prova comunque a riattivarlo (se il sistema nega il focus il video si
    // ferma e si riparte in silenzio, senza togliere niente a nessuno).
    const SILENT_MAX_MS = 120000;
    let silentSince = 0;
    let freeTicks = 0;
    let lastWhy = '';

    function silentTick() {
        // hls.js dà ai flussi dal vivo una durata finita che cresce (liveDurationInfinity spento): la durata infinita non basta
        // (registro del 21/12/2026: con la prima versione il canale si fermava ancora). mpegts.js è sempre dal vivo.
        let live = !isFinite(media.duration) || !!ts;
        try {
            if (!live && hls && hls.levels && hls.currentLevel >= 0 && hls.levels[hls.currentLevel] &&
                hls.levels[hls.currentLevel].details && hls.levels[hls.currentLevel].details.live) live = true;
        } catch (_) {
        }
        if (silentSince) {
            const busy = otherAudio(true);
            freeTicks = busy ? 0 : freeTicks + 1;
            if (freeTicks >= 2 || Date.now() - silentSince > SILENT_MAX_MS || !recover.wanted) {
                silentSince = 0;
                freeTicks = 0;
                media.muted = false;
                console.log('AABrowser TV: the sound is back');
                // Muto Chromium non teneva il focus audio e Android Auto restava su «pausa» (prova del 21/12/2026: il video
                // andava avanti ma il suono non tornava): una pausa e un play subito dopo rifanno la richiesta del focus
                // e gli eventi che rimettono a posto lo stato del player.
                if (!media.paused) {
                    media.pause();
                    const again = media.play();
                    if (again && again.catch) again.catch(() => {});
                }
            }
            return;
        }
        // Una riga quando lo stato «fermo da fuori» cambia, per capire dal registro perché non scatta (solo valori)
        if (media.paused && !silentSince) {
            const why = 'live=' + live + ' wanted=' + recover.wanted + ' other=' + otherAudio();
            if (why !== lastWhy) {
                lastWhy = why;
                console.log('AABrowser TV: stopped from outside, ' + why + ' dur=' + (isFinite(media.duration) ? 'finite' : 'inf') + ' hls=' + !!hls + ' ts=' + !!ts);
            }
        } else if (!media.paused) {
            lastWhy = '';
        }
        if (live && recover.wanted && media.paused && otherAudio()) {
            silentSince = Date.now();
            freeTicks = 0;
            media.muted = true;
            console.log('AABrowser TV: another app has the audio, the live channel goes on without sound');
            const attempt = media.play();
            if (attempt && attempt.catch) attempt.catch((e) => {
                console.log('AABrowser TV: muted play refused: ' + (e && e.name));
                silentSince = 0;
                media.muted = false;
            });
            else console.log('AABrowser TV: muted play asked');
        }
    }

    setInterval(() => {
        if (!current || nativeOn) return;
        silentTick();
        const action = recover.tick(Date.now(), {
            paused: media.paused,
            time: media.currentTime,
            otherAudio: media.paused && otherAudio()
        });
        if (action === 'play') {
            const attempt = media.play();
            if (attempt && attempt.catch) attempt.catch(() => {});
        } else if (action === 'restart') {
            play(current, true);
        }
    }, 1000);

    function stopPlayer() {
        if (hls) {
            try {
                hls.destroy();
            } catch (_) {
            }
            hls = null;
        }
        if (ts) {
            try {
                ts.pause();
                ts.unload();
                ts.detachMediaElement();
                ts.destroy();
            } catch (_) {
            }
            ts = null;
        }
        media.removeAttribute('src');
        try {
            media.load();
        } catch (_) {
        }
        document.body.classList.remove('has-video');
    }

    // Anche un preferito di un'altra lista: parte dalla sua, senza cambiare quella scelta
    // [auto]: lo riavvia la ripresa automatica (stesso canale): i suoi tentativi continuano, con le loro attese
    function play(channel, auto) {
        current = Object.assign({}, channel, { s: sourceOf(channel) });
        retried = false;
        recover.begin(!!auto);
        state.last = current;
        saveState();
        showChannel(current);
        redrawRows();
        showMessage(auto && recover.attempts >= 2 ? S.unavailable : S.loading);
        const token = ++playToken;
        api('play', { ch: current.k, source: current.s }).then((info) => {
            if (token !== playToken) return;
            stopPlayer();
            start(info);
        }).catch(() => {
            if (token !== playToken) return;
            showMessage(S.unavailable);
            // L'app o la rete non rispondono per un attimo: si riprova
            recover.error(Date.now());
        });
    }

    let playing = null; // l'indirizzo (dell'app) e il tipo dello stream in onda, per mandarlo sul cockpit

    let nativeOn = false; // l'ExoPlayer ha lo schermo: il <video> della pagina resta fermo e non va ripreso

    /** Passa il canale all'ExoPlayer dell'app; false se non si può (nessun numero dall'app, o il ponte manca). */
    function startNative(info) {
        if (!info.nativeId || !window.AndroidBridge || typeof window.AndroidBridge.playNative !== 'function') return false;
        if (!window.AndroidBridge.playNative(info.nativeId)) return false;
        nativeOn = true;
        stopPlayer();
        showMessage('');
        return true;
    }

    /** Un errore grave del player della pagina: in automatico ci pensa l'ExoPlayer, prima del messaggio. */
    function failed(info) {
        if (info.engine === 'auto' && !nativeOn && startNative(info)) return;
        showMessage(S.unavailable);
        recover.error(Date.now());
    }

    // La fila dei canali vicini per lo schermo intero dell'ExoPlayer (la vista nativa copre quella della pagina)
    window.__aabNativeList = () => {
        const index = current ? items.findIndex((channel) => sameChannel(channel, current)) : -1;
        const from = Math.max(0, (index < 0 ? 0 : index) - 6);
        return JSON.stringify(items.slice(from, from + 15).map((channel, n) => ({
            i: from + n, n: channel.n, c: from + n === index
        })));
    };
    window.__aabNativeZapTo = (index) => {
        if (items[index]) play(items[index]);
    };
    window.__aabNativeStep = (offset) => step(offset);
    window.__aabNativeEnded = (reason) => {
        nativeOn = false;
        if (reason === 'error') {
            showMessage(S.unavailable);
            recover.error(Date.now());
        } else {
            recover.userPause();
        }
    };

    function start(info) {
        playing = info;
        if (info.engine === 'exoplayer' && startNative(info)) return;
        ({ hls, ts } = window.AABStream.open(media, info, {
            hls: (player, data) => {
                // Un tentativo di ripresa, poi il messaggio
                if (!retried && data.type === Hls.ErrorTypes.NETWORK_ERROR) {
                    retried = true;
                    player.startLoad();
                } else if (!retried && data.type === Hls.ErrorTypes.MEDIA_ERROR) {
                    retried = true;
                    player.recoverMediaError();
                } else {
                    failed(info);
                }
            },
            ts: () => failed(info),
        }));
    }

    // Play: l'ultimo canale, mostrato all'apertura, parte al primo tocco; altrimenti riprende
    function resume() {
        recover.userPlay();
        if (current && !hls && !ts && !media.getAttribute('src')) {
            play(current);
            return;
        }
        const attempt = media.play();
        if (attempt && attempt.catch) attempt.catch(() => {});
    }

    // ------------------------------------------------------------------
    // La fila dei canali a schermo intero: il canale in onda al centro, da toccare per saltare dritti a uno
    // ------------------------------------------------------------------

    /** Quante schede stanno nella fila: una ogni 128 px circa, da 3 a 9. */
    function zapCount() {
        const width = byId('stage').clientWidth || window.innerWidth;
        const narrow = width <= 520;
        // Pannello: margini, tasti (⏮ ⏭ e, se c'è posto, le pagine) e nella Wide la fascia del tasto dell'host
        const free = width - 32 - (narrow ? 2 : 4) * 50 - (document.documentElement.classList.contains('in-wide') ? 96 : 0);
        return Math.max(3, Math.min(9, Math.floor(free / 128)));
    }

    function zapBounds() {
        const count = Math.min(zapCount(), items.length);
        const index = current ? items.findIndex((channel) => sameChannel(channel, current)) : -1;
        const centred = index < 0 ? 0 : index - Math.floor(count / 2);
        const max = Math.max(0, items.length - count);
        return { count, start: Math.min(max, Math.max(0, zapStart === null ? centred : zapStart)), max };
    }

    function renderZap() {
        zapStrip.textContent = '';
        if (!items.length) return;
        const { count, start } = zapBounds();
        for (let i = start; i < start + count; i++) {
            const channel = items[i];
            // Né <button> né «play» nei nomi delle classi: gli script generici di Android Auto cliccano per etichetta
            const chip = document.createElement('div');
            chip.className = 'zap-chip' + (sameChannel(channel, current) ? ' current' : '');
            chip.setAttribute('role', 'button');
            if (channel.l) {
                const logo = document.createElement('img');
                logo.referrerPolicy = 'no-referrer';
                logo.alt = '';
                logo.addEventListener('error', () => logo.remove());
                logo.src = channel.l;
                chip.appendChild(logo);
            }
            const name = document.createElement('div');
            name.className = 'zap-name';
            name.textContent = channel.n;
            chip.appendChild(name);
            const item = guideOf(channel);
            if (item) {
                const now = document.createElement('div');
                now.className = 'zap-now';
                now.dataset.title = item.t;
                chip.appendChild(now);
                chip.classList.add('has-now');
            }
            chip.addEventListener('click', () => {
                play(channel);
                zoom.keepBar();
            });
            zapStrip.appendChild(chip);
        }
        // Le misure ci sono solo con le schede nella pagina
        zapStrip.querySelectorAll('.zap-now').forEach((now) => ticker(now, now.dataset.title));
        paintZapStatus();
        // Le schede in vista: quello che manca arriva tra poco e la fila si ridisegna
        loadGuide(items.slice(start, start + count));
    }

    /** Scorre la fila di una pagina (tante schede quante se ne vedono), senza cambiare canale. */
    function pageZap(direction) {
        if (!items.length) return;
        const { count, start, max } = zapBounds();
        zapStart = Math.min(max, Math.max(0, start + direction * count));
        renderZap();
        zoom.keepBar();
    }

    function step(offset) {
        if (!items.length) return;
        const index = current ? items.findIndex((channel) => sameChannel(channel, current)) : -1;
        const target = index < 0 ? 0 : (index + offset + items.length) % items.length;
        play(items[target]);
        // La riga del canale resta in vista
        const top = target * ROW;
        if (top < channelsBox.scrollTop || top + ROW > channelsBox.scrollTop + channelsBox.clientHeight) {
            channelsBox.scrollTop = Math.max(0, top - ROW);
        }
    }

    media.addEventListener('playing', () => {
        showMessage('');
        document.body.classList.add('is-playing');
    });
    media.addEventListener('pause', () => document.body.classList.remove('is-playing'));
    media.addEventListener('loadedmetadata', () => {
        document.body.classList.toggle('has-video', media.videoWidth > 0);
    });
    media.addEventListener('error', () => {
        if (current && media.getAttribute('src')) failed(playing || {});
    });
    // Un flusso dal vivo che finisce è un flusso caduto: si riconnette
    media.addEventListener('ended', () => {
        if (current && media.getAttribute('src')) recover.error(Date.now());
    });

    // Tocco sul video: la barra con zoom, modo dell'immagine e schermo intero (video-zoom.js). A schermo intero compare
    // anche il pannello del cambio canale, e vale anche per un canale che non parte: altrimenti non si potrebbe cambiare
    // senza uscire dallo schermo intero
    const zoom = window.AABVideoZoom.attach({
        stage: byId('stage'),
        video: media,
        strings: config.zoom,
        isVideo: () => document.body.classList.contains('has-video') || (!!current && !!document.fullscreenElement),
        cockpit: () => (current && playing && (hls || ts || media.getAttribute('src'))
            ? { src: playing.url, kind: playing.kind, title: current.n, seconds: 0 }
            : null),
        // Lo stream si chiude del tutto: con un abbonamento da una connessione sola il cockpit resterebbe fuori
        cockpitSent: () => {
            userPause();
            stopPlayer();
        },
    });

    // Cambio canale a schermo intero: ⏮ ⏭ cambiano di uno (gli stessi canali di ⏮ ⏭ di sotto: l'elenco mostrato), «‹‹» e «››» scorrono
    // la fila di una pagina senza cambiare canale, e la barra resta in vista
    byId('zapPrevious').addEventListener('click', () => {
        step(-1);
        zoom.keepBar();
    });
    byId('zapNext').addEventListener('click', () => {
        step(1);
        zoom.keepBar();
    });
    byId('zapPagePrevious').addEventListener('click', () => pageZap(-1));
    byId('zapPageNext').addEventListener('click', () => pageZap(1));
    // La fila si disegna quando la barra compare (la larghezza vale solo a schermo intero) e a ogni cambio di misure
    new MutationObserver(() => {
        if (byId('stage').classList.contains('bar-shown')) renderZap();
    }).observe(byId('stage'), { attributes: true, attributeFilter: ['class'] });
    document.addEventListener('fullscreenchange', () => renderZap());
    window.addEventListener('resize', () => {
        paintGuide();
        renderZap();
    });
    // Senza video (canale che parte o non parte) la copertina sta sopra il riquadro e prende lei il tocco
    byId('art').addEventListener('click', () => {
        if (document.fullscreenElement) zoom.toggleBar();
    });

    byId('playToggle').addEventListener('click', () => {
        if (!current) {
            if (items.length) play(items[0]);
        } else if (media.paused) {
            resume();
        } else {
            userPause();
        }
    });
    byId('next').addEventListener('click', () => step(1));
    byId('previous').addEventListener('click', () => step(-1));

    if ('mediaSession' in navigator) {
        const handlers = {
            play: () => resume(),
            pause: () => userPause(),
            nexttrack: () => step(1),
            previoustrack: () => step(-1)
        };
        Object.keys(handlers).forEach((action) => {
            try {
                navigator.mediaSession.setActionHandler(action, handlers[action]);
            } catch (_) {
            }
        });
    }

    // ------------------------------------------------------------------
    // Comandi vocali: la richiesta la tiene l'app (MediaVoice)
    // ------------------------------------------------------------------

    let ready = Promise.resolve();

    // Prima nella lista scelta, poi nelle altre: i risultati sicuri vincono, altrimenti i primi trovati
    async function findChannels(query) {
        let first = null;
        const others = picker.list().map((source) => source.id).filter((id) => id !== state.source);
        for (const id of [state.source].concat(others)) {
            let data;
            try {
                data = await api('channels', { q: query, source: id });
            } catch (_) {
                continue;
            }
            if (data.channels.some((channel) => channel.m >= data.confident)) return { id, data };
            if (!first && data.channels.length) first = { id, data };
        }
        return first;
    }

    async function runVoiceSearch(voice) {
        const token = ++loadToken;
        clearTimeout(searchTimer);
        showMessage(S.loading);
        const found = await findChannels(voice.query);
        if (token !== loadToken) return;
        const channels = found ? found.data.channels : [];
        const confident = found ? channels.filter((channel) => channel.m >= found.data.confident) : [];
        if (!confident.length && voice.fallback) {
            showMessage('');
            request('/api/voice/fallback').catch(() => {});
            return;
        }
        if (found && found.id !== state.source) await selectSource(found.id, false);
        ++loadToken;
        searchInput.value = voice.query;
        setItems(channels);
        showMessage(channels.length ? '' : S.noResults);
        if (voice.play && confident.length) play(confident.find(isFavorite) || confident[0]);
    }

    async function runVoice(voice) {
        if (voice.action === 'pause') {
            userPause();
        } else if (voice.action === 'next') {
            step(1);
        } else if (voice.action === 'previous') {
            step(-1);
        } else if (voice.query) {
            await runVoiceSearch(voice);
        } else if ((voice.play || voice.action === 'play') && media.paused) {
            if (current) resume();
            else if (items.length) play(items[0]);
        }
    }

    window.aabVoice = async function () {
        await ready;
        try {
            const voice = await request('/api/voice', { section: 'tv' });
            if (voice.query || voice.play || voice.action) await runVoice(voice);
        } catch (_) {
            // Il comando resta senza effetto: la pagina continua come prima
        }
    };

    // ------------------------------------------------------------------
    // Avvio
    // ------------------------------------------------------------------

    searchInput.placeholder = S.search || '';
    byId('refresh').addEventListener('click', () => {
        if (state.source) selectSource(state.source, true);
    });

    if (!config.sources.length) {
        byId('source').hidden = true;
        byId('refresh').hidden = true;
        showMessage(S.noSources);
        return;
    }
    const sameLocale = state.locale === config.locale;
    const source = sameLocale && picker.has(state.source)
        ? state.source
        : config.sources[0].id;
    state.locale = config.locale;
    // L'ultimo canale, anche di un'altra lista: ▶ lo fa ripartire dalla sua
    if (state.last && state.last.s && picker.has(state.last.s)) {
        current = state.last;
        showChannel(current);
    }
    ready = selectSource(source, false);
    window.aabVoice();
})();
