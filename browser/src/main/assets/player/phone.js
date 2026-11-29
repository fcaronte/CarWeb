/*
 * Telefono e messaggi: le conversazioni delle app di messaggi (dalle notifiche), la lettura a voce e la risposta dettata o scritta.
 * Tutti i dati vengono dall'app (token nella pagina); il testo dei messaggi non si salva da nessuna parte.
 */
(function (root) {
    'use strict';

    const config = root.AAB_PHONE || { token: '', strings: {} };
    const S = config.strings || {};
    const byId = (id) => document.getElementById(id);
    const api = (path, params) => {
        const url = new URL(path, location.href);
        url.searchParams.set('t', config.token);
        Object.keys(params || {}).forEach((key) => url.searchParams.set(key, params[key]));
        return url.toString();
    };
    const getJson = (path, params) => fetch(api(path, params), { cache: 'no-store' }).then((r) => (r.ok ? r.json() : Promise.reject(r.status)));

    const listView = byId('listView');
    const threadView = byId('threadView');
    const notice = byId('notice');
    const conversationsList = byId('conversations');
    const bubbles = byId('bubbles');
    const replyText = byId('replyText');
    const dictateButton = byId('dictateButton');
    const sendButton = byId('sendButton');
    const threadNotice = byId('threadNotice');

    let current = null;          // id della conversazione aperta
    let canReply = false;
    let listTimer = 0;
    let threadTimer = 0;
    let dictationTimer = 0;

    const callsView = byId('callsView');
    const callCard = byId('callCard');
    const callSearch = byId('callSearch');
    const callButton = byId('callButton');
    const callsNotice = byId('callsNotice');

    document.title = S.title || document.title;
    byId('tabMessages').textContent = S.messages || 'Messages';
    byId('tabCalls').textContent = S.calls || 'Calls';
    byId('answerButton').textContent = S.calls_answer || 'Answer';
    callButton.textContent = S.calls_call || 'Call';
    callSearch.placeholder = S.calls_search || '';
    byId('favTitle').textContent = S.fav_title || 'Favorites';
    byId('recentTitle').textContent = S.calls_recent || '';
    sendButton.textContent = S.send || 'Send';
    replyText.placeholder = S.typeHint || '';
    dictateButton.setAttribute('aria-label', S.dictate || 'Dictate');
    byId('voiceButton').setAttribute('aria-label', S.voiceNote || 'Voice message');
    byId('speakButton').setAttribute('aria-label', S.readAloud || 'Read aloud');
    byId('threadBack').setAttribute('aria-label', S.back || 'Back');

    function timeText(ms) {
        const date = new Date(ms);
        const today = new Date();
        const sameDay = date.toDateString() === today.toDateString();
        return sameDay ? date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
            : date.toLocaleDateString([], { day: '2-digit', month: '2-digit' });
    }

    function showNotice(box, text) {
        box.textContent = text || '';
        box.hidden = !text;
    }

    // --- Elenco ---

    function renderList(items, hideText) {
        conversationsList.replaceChildren(...items.map((c) => {
            const li = document.createElement('li');
            li.dataset.id = c.id;
            const top = document.createElement('div');
            top.className = 'conv-top';
            const title = document.createElement('span');
            title.className = 'conv-title';
            title.textContent = c.title;
            const time = document.createElement('span');
            time.className = 'conv-time';
            time.textContent = c.app + ' · ' + timeText(c.time);
            top.append(title, time);
            const preview = document.createElement('div');
            preview.className = 'conv-preview';
            preview.textContent = hideText || !c.preview ? (S.hidden || '') : c.preview;
            li.append(top, preview);
            li.addEventListener('click', () => openThread(c.id));
            return li;
        }));
    }

    async function refreshList() {
        try {
            const status = await getJson('/api/phone/status');
            if (!status.access) {
                conversationsList.replaceChildren();
                showNotice(notice, S.noAccess);
                return;
            }
            const data = await getJson('/api/phone/messages');
            showNotice(notice, data.conversations.length ? '' : S.noMessages);
            renderList(data.conversations, status.hideText);
        } catch (e) {}
    }

    // --- Una conversazione ---

    function renderThread(data) {
        byId('threadTitle').textContent = data.title + ' · ' + data.app;
        canReply = data.canReply;
        byId('voiceBar').hidden = !data.voice;
        byId('voiceBar').textContent = '▶  ' + (S.voiceNote || 'Voice message');
        byId('composer').hidden = !canReply;
        showNotice(threadNotice, canReply ? '' : S.cannotReply);
        const stick = bubbles.scrollTop + bubbles.clientHeight >= bubbles.scrollHeight - 40;
        bubbles.replaceChildren(...data.messages.map((m) => {
            const li = document.createElement('li');
            if (m.from) {
                const from = document.createElement('span');
                from.className = 'bubble-from';
                from.textContent = m.from;
                li.append(from);
            }
            li.append(document.createTextNode(m.text || (S.hidden || '')));
            // Un messaggio vocale: il suo tasto per ascoltarlo (la sua ora dice quale file; un altro tocco lo ferma)
            if (m.voice) {
                const play = document.createElement('button');
                play.className = 'bubble-play';
                play.type = 'button';
                play.textContent = voiceAt === m.time ? '■' : '▶';
                play.setAttribute('aria-label', S.voiceNote || 'Voice message');
                play.addEventListener('click', (event) => {
                    event.stopPropagation();
                    const stop = voiceAt === m.time;
                    voiceAt = stop ? 0 : m.time;
                    play.textContent = stop ? '▶' : '■';
                    fetch(api('/api/phone/voicenote', stop ? { op: 'stop' } : { id: current, at: m.time })).catch(() => {});
                });
                li.append(play);
            }
            return li;
        }));
        if (stick) bubbles.scrollTop = bubbles.scrollHeight;
    }

    async function refreshThread() {
        if (!current) return;
        try {
            renderThread(await getJson('/api/phone/thread', { id: current }));
        } catch (e) {
            // La notifica è sparita (letta o chiusa): si torna all'elenco
            closeThread();
        }
    }

    function openThread(id) {
        current = id;
        listView.hidden = true;
        threadView.hidden = false;
        replyText.value = '';
        showNotice(threadNotice, '');
        refreshThread().then(() => { bubbles.scrollTop = bubbles.scrollHeight; });
        clearInterval(threadTimer);
        threadTimer = setInterval(refreshThread, 3000);
    }

    function closeThread() {
        clearInterval(threadTimer);
        clearInterval(dictationTimer);
        fetch(api('/api/phone/stop-speaking')).catch(() => {});
        getJson('/api/phone/dictate', { op: 'cancel' }).catch(() => {});
        dictateButton.classList.remove('listening');
        current = null;
        threadView.hidden = true;
        listView.hidden = false;
        refreshList();
    }

    // --- Dettatura e invio ---

    function dictationFinished(state) {
        clearInterval(dictationTimer);
        dictateButton.classList.remove('listening');
        dictateButton.setAttribute('aria-label', S.dictate || 'Dictate');
        if (state.phase === 'done' && state.text) {
            replyText.value = state.text;
            replyText.focus();
            showNotice(threadNotice, '');
        } else if (state.phase === 'no_permission') {
            showNotice(threadNotice, S.noMic);
        } else if (state.phase === 'unavailable') {
            showNotice(threadNotice, S.noSpeech);
        } else if (state.phase === 'error') {
            showNotice(threadNotice, S.dictationError);
        }
    }

    dictateButton.addEventListener('click', async () => {
        if (dictateButton.classList.contains('listening')) {
            const state = await getJson('/api/phone/dictate', { op: 'stop' }).catch(() => null);
            if (state) dictationFinished(state);
            return;
        }
        showNotice(threadNotice, '');
        const first = await getJson('/api/phone/dictate', { op: 'start' }).catch(() => null);
        if (!first || first.phase === 'no_permission' || first.phase === 'unavailable') {
            if (first) dictationFinished(first);
            return;
        }
        dictateButton.classList.add('listening');
        dictateButton.setAttribute('aria-label', S.stop || 'Stop');
        showNotice(threadNotice, S.listening);
        clearInterval(dictationTimer);
        dictationTimer = setInterval(async () => {
            const state = await getJson('/api/phone/dictate', { op: 'state' }).catch(() => null);
            if (!state) return;
            // Il testo si vede mentre si parla, da correggere prima di inviare
            if (state.text) replyText.value = state.text;
            if (state.phase !== 'listening') dictationFinished(state);
        }, 400);
    });

    async function send() {
        const text = replyText.value.trim();
        if (!text || !current || !canReply) return;
        sendButton.disabled = true;
        try {
            const result = await getJson('/api/phone/reply', { id: current, text: text });
            if (result.ok) {
                replyText.value = '';
                lastDraft = '';
                showNotice(threadNotice, S.sent);
                setTimeout(() => showNotice(threadNotice, ''), 2500);
            } else {
                showNotice(threadNotice, S.sendFailed);
            }
        } catch (e) {
            showNotice(threadNotice, S.sendFailed);
        } finally {
            sendButton.disabled = false;
        }
    }

    sendButton.addEventListener('click', send);
    replyText.addEventListener('keydown', (event) => {
        if (event.key === 'Enter') send();
    });
    byId('speakButton').addEventListener('click', () => {
        if (current) fetch(api('/api/phone/speak', { id: current })).catch(() => {});
    });
    let voicePlaying = false;
    let voiceAt = 0; // l'ora del messaggio vocale che suona dal suo tasto (0 = nessuno)
    byId('voiceBar').addEventListener('click', () => {
        if (!current) return;
        voicePlaying = !voicePlaying;
        fetch(api('/api/phone/voicenote', voicePlaying ? { id: current } : { op: 'stop' })).catch(() => {});
    });
    byId('threadBack').addEventListener('click', closeThread);

    // Indietro (tasto di Android, dell'auto) chiude prima la conversazione
    window.aabPhoneBack = function () {
        if (current) { closeThread(); return true; }
        if (tab === 'calls') { showTab('messages'); return true; }
        return false;
    };

    // --- Schede, chiamate ---

    let tab = 'messages';
    function showTab(next) {
        tab = next;
        byId('tabMessages').classList.toggle('active', tab === 'messages');
        byId('tabCalls').classList.toggle('active', tab === 'calls');
        if (current) closeThread();
        listView.hidden = tab !== 'messages';
        callsView.hidden = tab !== 'calls';
        if (tab === 'calls') { loadFavorites().then(refreshRecents); }
    }
    byId('tabMessages').addEventListener('click', () => showTab('messages'));
    byId('tabCalls').addEventListener('click', () => showTab('calls'));

    let callState = 'idle';
    let permissionNotice = false; // l'avviso dei permessi si toglie da solo appena ci sono
    async function refreshCall() {
        try {
            const data = await getJson('/api/phone/callstate');
            callState = data.state;
            const active = data.state !== 'idle';
            callCard.hidden = !active;
            if (active) {
                byId('callState').textContent = data.state === 'ringing' ? (S.calls_incoming || '') : (S.calls_in_progress || '');
                byId('callName').textContent = data.name || data.number || '';
                byId('answerButton').hidden = data.state !== 'ringing';
                byId('hangupButton').textContent = data.state === 'ringing' ? (S.calls_decline || 'Decline') : (S.calls_hangup || 'Hang up');
            }
            if (data.missing && data.missing.length && tab === 'calls') { permissionNotice = true; showNotice(callsNotice, S.calls_no_permission); }
            else if (permissionNotice) { permissionNotice = false; showNotice(callsNotice, ''); }
        } catch (e) {}
    }
    byId('answerButton').addEventListener('click', () => getJson('/api/phone/answer').then(refreshCall).catch(() => {}));
    byId('hangupButton').addEventListener('click', () => getJson('/api/phone/hangup').then(refreshCall).catch(() => {}));

    // I contatti preferiti (stella): nome, numero e codice del contatto; si ricaricano a ogni cambio
    let favorites = [];
    const digitsOf = (number) => String(number || '').replace(/[^0-9+]/g, '');
    const isFavorite = (number) => favorites.some((f) => digitsOf(f.number) === digitsOf(number));

    // Foto del contatto, o un cerchio con l'iniziale
    function avatar(name, contactId) {
        const box = document.createElement('span');
        box.className = 'avatar';
        const initial = (String(name || '?').trim()[0] || '?').toUpperCase();
        box.textContent = initial;
        if (contactId > 0) {
            const img = document.createElement('img');
            img.alt = '';
            img.addEventListener('load', () => { box.textContent = ''; box.append(img); });
            img.src = api('/api/phone/photo', { c: contactId });
        }
        return box;
    }

    // [contact] = { name, number, c }: con il numero compare la stella
    function entryRow(title, subtitle, onTap, missed, contact) {
        const li = document.createElement('li');
        li.className = 'entry';
        const top = document.createElement('div');
        top.className = 'conv-top';
        const name = document.createElement('span');
        name.className = 'conv-title';
        name.textContent = title;
        const meta = document.createElement('span');
        meta.className = 'conv-time' + (missed ? ' missed' : '');
        meta.textContent = subtitle;
        top.append(name, meta);
        if (contact) li.append(avatar(contact.name || contact.number, contact.c));
        li.append(top);
        if (contact && contact.number) {
            const star = document.createElement('button');
            star.className = 'star' + (isFavorite(contact.number) ? ' on' : '');
            star.textContent = isFavorite(contact.number) ? '★' : '☆';
            star.setAttribute('aria-label', isFavorite(contact.number) ? (S.fav_remove || '') : (S.fav_add || ''));
            star.addEventListener('click', (event) => {
                event.stopPropagation();
                setFavorite(contact, !isFavorite(contact.number));
            });
            li.append(star);
        }
        li.addEventListener('click', onTap);
        return li;
    }

    async function setFavorite(contact, on) {
        const data = await getJson('/api/phone/favorite', {
            on: on ? '1' : '0', name: contact.name || contact.number, number: contact.number, c: contact.c || 0
        }).catch(() => null);
        if (data) favorites = data.favorites;
        renderFavorites();
        refreshRecents();
        if (callSearch.value.trim()) callSearch.dispatchEvent(new Event('input'));
    }

    function renderFavorites() {
        byId('favTitle').hidden = !favorites.length;
        byId('favGrid').replaceChildren(...favorites.map((f) => {
            const tile = document.createElement('button');
            tile.className = 'fav';
            const label = document.createElement('span');
            label.className = 'fav-name';
            label.textContent = f.name;
            tile.title = f.name;
            tile.setAttribute('aria-label', f.name);
            tile.append(avatar(f.name, f.c), label);
            tile.addEventListener('click', () => placeCall(f.number));
            return tile;
        }));
    }

    async function loadFavorites() {
        const data = await getJson('/api/phone/favorites').catch(() => ({ favorites: [] }));
        favorites = data.favorites;
        renderFavorites();
    }

    async function placeCall(number) {
        showNotice(callsNotice, '');
        const result = await getJson('/api/phone/call', { number: number }).catch(() => null);
        if (!result || !result.ok) showNotice(callsNotice, S.calls_failed);
    }

    async function refreshRecents() {
        try {
            const data = await getJson('/api/phone/recents');
            // Chiamate di fila con la stessa persona: una riga sola con il numero di volte (×4); vale l'ultima (la più recente)
            const groups = [];
            data.recents.forEach((r) => {
                const last = groups[groups.length - 1];
                if (last && last.r.number === r.number) last.count += 1;
                else groups.push({ r: r, count: 1 });
            });
            const rows = groups.map(({ r, count }) => entryRow(r.name || r.number,
                timeText(r.time) + (r.type === 3 ? ' · ' + (S.calls_missed || '') : '') + (count > 1 ? ' · ×' + count : ''),
                () => placeCall(r.number), r.type === 3, { name: r.name, number: r.number, c: r.c }));
            byId('recents').replaceChildren(...rows);
            if (!rows.length) showNotice(callsNotice, S.calls_no_recent);
        } catch (e) {}
    }

    // Tastiera numerica: ogni tasto aggiunge una cifra; il campo cerca per nome (lettere) o per numero e, con le sole cifre, anche i
    // nomi le cui lettere stanno su quei tasti
    const KEYS = [['1', ''], ['2', 'ABC'], ['3', 'DEF'], ['⌫', ''], ['4', 'GHI'], ['5', 'JKL'], ['6', 'MNO'], ['', ''],
        ['7', 'PQRS'], ['8', 'TUV'], ['9', 'WXYZ'], ['', ''], ['*', ''], ['0', '+'], ['#', ''], ['', '']];
    byId('keypad').replaceChildren(...KEYS.map(([key, letters]) => {
        // Un posto vuoto resta vuoto (il # sta accanto allo 0, non in fondo alla riga di 7 8 9)
        if (!key) {
            const spacer = document.createElement('span');
            spacer.setAttribute('aria-hidden', 'true');
            return spacer;
        }
        const button = document.createElement('button');
        button.className = 'key' + (key === '⌫' ? ' erase' : '');
        button.append(document.createTextNode(key));
        if (letters) {
            const small = document.createElement('small');
            small.textContent = letters;
            button.append(small);
        }
        const press = (text) => {
            callSearch.value = text === '⌫' ? callSearch.value.slice(0, -1) : callSearch.value + text;
            callSearch.dispatchEvent(new Event('input'));
        };
        if (key === '0') {
            // Pressione lunga sullo 0 = «+» (come sui telefoni); il tocco breve resta «0»
            let timer = 0;
            let longDone = false;
            const cancel = () => clearTimeout(timer);
            button.addEventListener('pointerdown', () => {
                longDone = false;
                cancel();
                timer = setTimeout(() => { longDone = true; press('+'); }, 500);
            });
            ['pointerup', 'pointerleave', 'pointercancel'].forEach((name) => button.addEventListener(name, cancel));
            button.addEventListener('contextmenu', (event) => event.preventDefault());
            button.addEventListener('click', () => { if (longDone) longDone = false; else press('0'); });
            return button;
        }
        button.addEventListener('click', () => press(key));
        return button;
    }));

    let searchTimer = 0;
    const DIGITS = /^[0-9+*#\s-]+$/;
    callSearch.addEventListener('input', () => {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(async () => {
            const q = callSearch.value.trim();
            const numeric = DIGITS.test(q);
            if (!q || (!numeric && q.length < 2)) {
                byId('contactResults').replaceChildren();
                return;
            }
            const data = await getJson('/api/phone/contacts', { q: q }).catch(() => ({ contacts: [] }));
            byId('contactResults').replaceChildren(...data.contacts.map((c) => entryRow(c.name, c.number, () => placeCall(c.number), false, c)));
        }, 200);
    });
    callButton.addEventListener('click', () => {
        const q = callSearch.value.trim();
        if (/^[0-9+*#\s-]+$/.test(q)) placeCall(q);
    });

    // La risposta dettata a voce (comando vocale): si apre la conversazione e il testo va nel campo, da inviare con un tocco
    let lastDraft = '';
    async function refreshDraft() {
        try {
            const draft = await getJson('/api/phone/draft');
            if (!draft.id) { lastDraft = ''; return; }
            const key = draft.id + '|' + draft.text;
            if (key === lastDraft) return;
            lastDraft = key;
            if (tab !== 'messages') showTab('messages');
            if (current !== draft.id) openThread(draft.id);
            setTimeout(() => { replyText.value = draft.text; }, 400);
        } catch (e) {}
    }
    setInterval(refreshDraft, 1200);

    showTab(config.initial === 'calls' ? 'calls' : 'messages');
    refreshList();
    refreshCall();
    listTimer = setInterval(() => { if (!current && tab === 'messages') refreshList(); }, 3000);
    setInterval(refreshCall, 1500);
})(typeof window !== 'undefined' ? window : globalThis);
