/*
 * Prova touch (solo build debug): i tocchi veri che la sonda di Shizuku vede sul display di Android Auto (arancione) e i gesti
 * che Android Auto manda alla Wide (azzurro: onClick, onScroll, onFling, onScale), uno accanto all'altro. Il riconoscimento dei
 * gesti e la conversione display → superficie sono nell'app (Kotlin, con i test): la pagina disegna quello che riceve da
 * /api/touchtest/poll ogni 100 ms. NON provata in auto.
 *
 * Coordinate: l'app manda tutto in px della superficie della Wide; qui si convertono in px CSS dello stage con l'origine della
 * WebView sulla superficie e la scala (px della WebView per px CSS = larghezza della WebView / innerWidth).
 */
(function (root) {
    'use strict';

    // ------------------------------------------------------------------ parti pure (testate con node)

    // Px della WebView per px CSS: la pagina nella Wide è in scala (circa 0,74), quindi non si fida di devicePixelRatio
    function cssScale(webWidth, innerWidth) {
        return webWidth > 0 && innerWidth > 0 ? webWidth / innerWidth : 1;
    }

    function surfaceToCss(value, origin, scale, stageOffset) {
        return (value - origin) / scale - (stageOffset || 0);
    }

    function cssToSurface(value, origin, scale) {
        return origin + value * scale;
    }

    // Il bersaglio più vicino al punto toccato (px della superficie), entro maxDist; null se nessuno
    function nearestTarget(targets, x, y, maxDist) {
        let best = null;
        for (const target of targets) {
            const dx = x - target.x;
            const dy = y - target.y;
            const dist = Math.hypot(dx, dy);
            if (dist <= maxDist && (!best || dist < best.dist)) best = { id: target.id, dx, dy, dist };
        }
        return best;
    }

    function fmtError(error) {
        if (!error) return '-';
        const sign = (v) => (v >= 0 ? '+' : '') + Math.round(v);
        return sign(error.dx) + ',' + sign(error.dy) + ' (' + error.dist.toFixed(1) + ' px)';
    }

    // Chiaro o scuro dal colore di sfondo del tema (r, g, b 0-255)
    function isLight(r, g, b) {
        return 0.299 * r + 0.587 * g + 0.114 * b > 140;
    }

    function hostText(entry) {
        switch (entry.k) {
            case 'click':
                return 'click a ' + Math.round(entry.x) + ',' + Math.round(entry.y);
            case 'scroll':
                return 'scroll ' + Math.round(entry.dx) + ',' + Math.round(entry.dy);
            case 'fling':
                return 'fling ' + Math.round(entry.dx) + ',' + Math.round(entry.dy) + ' px/s';
            case 'scale':
                return 'scala x' + Number(entry.sc).toFixed(2) + ' in ' + Math.round(entry.x) + ',' + Math.round(entry.y);
            default:
                return entry.k;
        }
    }

    const GESTURE_NAMES = {
        TAP: 'tap',
        LONG_PRESS: 'pressione prolungata',
        DRAG: 'trascinamento',
        SWIPE: 'swipe',
        PINCH: 'pizzico',
        MULTI_TAP: 'tap a più dita',
        MULTI_DRAG: 'trascinamento a più dita'
    };
    const DIRECTION_NAMES = { LEFT: 'sinistra', RIGHT: 'destra', UP: 'su', DOWN: 'giù', NONE: '' };

    function gestureText(g) {
        const name = GESTURE_NAMES[g.kind] || g.kind;
        const dir = DIRECTION_NAMES[g.dir] || '';
        switch (g.kind) {
            case 'TAP':
            case 'LONG_PRESS':
                return name + ' (' + g.ms + ' ms)';
            case 'DRAG':
                return name + ' ' + dir + ' ' + Math.round(g.dist) + ' px (' + g.ms + ' ms)';
            case 'SWIPE':
                return name + ' ' + dir + ' ' + Math.round(g.dist) + ' px a ' + Math.round(g.v) + ' px/s';
            case 'PINCH':
                return name + ' x' + Number(g.scale).toFixed(2) + ', ' + g.fingers + ' dita';
            default:
                return name + ', ' + g.fingers + ' dita';
        }
    }

    root.AABTouchTest = { cssScale, surfaceToCss, cssToSurface, nearestTarget, fmtError, isLight, hostText, gestureText };

    if (typeof document === 'undefined' || !document.getElementById('stage')) return;

    // ------------------------------------------------------------------ pagina

    const config = root.AAB_TOUCHTEST || { token: '' };
    const $ = (id) => document.getElementById(id);
    const stage = $('stage');
    const canvas = $('trace');
    const ctx = canvas.getContext('2d');
    const TARGET_IDS = ['tl', 'tr', 'c', 'bl', 'br'];
    const TARGET_LABEL = { tl: '↖', tr: '↗', c: '●', bl: '↙', br: '↘' };
    const FADE_MS = 5000;
    const MATCH_PX = 220; // un tocco più lontano di così da ogni bersaglio non conta

    let since = 0;
    let state = null;
    let polling = false;
    let stopped = false;
    let toastTimer = 0;
    const strokes = []; // tracce disegnate: { kind, pts, born, ... }
    const live = {}; // tracce della sonda ancora in corso, per dito
    let hostCursor = null;
    let hostCursorAt = 0;
    const results = {}; // id -> { probe, host }

    function setLight() {
        const m = /rgba?\((\d+),\s*(\d+),\s*(\d+)/.exec(getComputedStyle(document.body).backgroundColor);
        if (m && isLight(+m[1], +m[2], +m[3])) document.documentElement.setAttribute('data-light', '');
        else document.documentElement.removeAttribute('data-light');
    }

    function api(path, params) {
        const q = new URLSearchParams(Object.assign({ t: config.token }, params || {}));
        return fetch('/api/touchtest/' + path + '?' + q.toString(), { cache: 'no-store' });
    }

    function toast(text) {
        const box = $('toast');
        box.textContent = text;
        box.hidden = false;
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => { box.hidden = true; }, 3500);
    }

    // ----- geometria

    function layout() {
        const s = state && state.surface;
        const scale = cssScale(s ? s.ww : 0, root.innerWidth);
        const rect = stage.getBoundingClientRect();
        return { ox: s ? s.ox : 0, oy: s ? s.oy : 0, scale, left: rect.left, top: rect.top };
    }

    function toStageX(sx, l) { return surfaceToCss(sx, l.ox, l.scale, l.left); }
    function toStageY(sy, l) { return surfaceToCss(sy, l.oy, l.scale, l.top); }

    // Il centro di ogni bersaglio in px della superficie
    function targetPoints() {
        const l = layout();
        return TARGET_IDS.map((id) => {
            const r = $('t-' + id).getBoundingClientRect();
            return {
                id,
                x: cssToSurface(r.left + r.width / 2, l.ox, l.scale),
                y: cssToSurface(r.top + r.height / 2, l.oy, l.scale)
            };
        });
    }

    function resizeCanvas() {
        canvas.width = Math.max(1, stage.clientWidth);
        canvas.height = Math.max(1, stage.clientHeight);
    }

    // ----- stato

    function paintStatus(s) {
        const shizuku = $('stShizuku');
        shizuku.textContent = 'Shizuku: ' + (s.shizuku === 'ready' ? 'sì' : 'no (' + s.shizuku + ')');
        shizuku.className = s.shizuku === 'ready' ? 'ok' : 'bad';
        const d = s.display;
        const display = $('stDisplay');
        display.textContent = d ? 'Display: ' + d.id + ' ' + d.w + 'x' + d.h + (d.weak ? ' (incerto)' : '') +
            (s.surface ? ' · superficie ' + s.surface.w + 'x' + s.surface.h : '') : 'Display: non trovato';
        display.className = d && !d.weak ? 'ok' : 'bad';
        const monitor = $('stMonitor');
        const m = s.monitor || {};
        monitor.textContent = 'Monitor: ' + (m.state === 'active' ? 'attivo' : (m.state || '?') + ' - ' + (m.message || ''));
        monitor.className = m.state === 'active' ? 'ok' : 'bad';
        if (s.locked) monitor.textContent = 'Monitor: fermo, auto in movimento';
        const c = s.counters || { probe: 0, host: 0 };
        $('gCount').textContent = 'eventi sonda ' + c.probe + ' · gesti host ' + c.host;
    }

    // ----- eventi

    function handle(entry) {
        const l = layout();
        if (entry.t === 'p') handleProbe(entry, l);
        else if (entry.t === 'g') handleGesture(entry, l);
        else if (entry.t === 'h') handleHost(entry, l);
    }

    function handleProbe(e, l) {
        const now = Date.now();
        for (let i = 0; i < e.n; i++) {
            const x = toStageX(e.sx[i], l);
            const y = toStageY(e.sy[i], l);
            if (!live[i] || e.a === 'DOWN' || (e.a === 'PDOWN' && i === e.n - 1)) {
                live[i] = { kind: 'probe', pts: [], born: now };
                strokes.push(live[i]);
            }
            live[i].pts.push([x, y]);
            live[i].born = now;
        }
        if (e.a === 'UP' || e.a === 'CANCEL') for (const k of Object.keys(live)) delete live[k];
    }

    function handleGesture(g, l) {
        const x = toStageX(g.sx1, l);
        const y = toStageY(g.sy1, l);
        strokes.push({ kind: 'label', x, y, text: gestureText(g), born: Date.now() });
        $('gSonda').textContent = 'sonda: ' + gestureText(g) + ' · ' + g.fingers + (g.fingers === 1 ? ' dito' : ' dita');
        if (g.kind === 'TAP' || g.kind === 'LONG_PRESS') matchTarget(g.sx1, g.sy1, 'probe');
    }

    function handleHost(h, l) {
        const now = Date.now();
        $('gHost').textContent = 'host: ' + hostText(h);
        if (h.lat !== undefined) $('gLatency').textContent = 'latenza sonda → host: ' + h.lat + ' ms';
        if (h.k === 'click') {
            strokes.push({ kind: 'ring', x: toStageX(h.x, l), y: toStageY(h.y, l), r: 18, born: now });
            matchTarget(h.x, h.y, 'host');
        } else if (h.k === 'scroll') {
            // L'host dà solo le distanze (mai la posizione): il tratto parte dal centro e si somma
            const w = stage.clientWidth, hgt = stage.clientHeight;
            if (!hostCursor || now - hostCursorAt > 800) hostCursor = [w / 2, hgt / 2];
            hostCursorAt = now;
            const next = [
                Math.min(w, Math.max(0, hostCursor[0] - h.dx / l.scale)),
                Math.min(hgt, Math.max(0, hostCursor[1] - h.dy / l.scale))
            ];
            strokes.push({ kind: 'host-line', pts: [hostCursor, next], born: now });
            hostCursor = next;
        } else if (h.k === 'fling') {
            const from = hostCursor || [stage.clientWidth / 2, stage.clientHeight / 2];
            const len = Math.min(140, Math.hypot(h.dx, h.dy) / 20);
            const angle = Math.atan2(h.dy, h.dx);
            strokes.push({ kind: 'arrow', from, to: [from[0] + Math.cos(angle) * len, from[1] + Math.sin(angle) * len], born: now });
        } else if (h.k === 'scale') {
            strokes.push({ kind: 'ring', x: toStageX(h.x, l), y: toStageY(h.y, l), r: 30 * h.sc, text: 'x' + Number(h.sc).toFixed(2), born: now });
        }
    }

    // Un tocco vicino a un bersaglio: lo scarto sulla superficie, dalla sonda e dall'host
    function matchTarget(sx, sy, source) {
        const hit = nearestTarget(targetPoints(), sx, sy, MATCH_PX);
        if (!hit) return;
        results[hit.id] = results[hit.id] || {};
        results[hit.id][source] = hit;
        $('t-' + hit.id).classList.add('done');
        paintTargets();
        sendTargets();
    }

    function targetsText() {
        return TARGET_IDS.map((id) => {
            const r = results[id] || {};
            return id + ' sonda ' + fmtError(r.probe) + ' host ' + fmtError(r.host);
        }).join(' | ');
    }

    function paintTargets() {
        for (const id of TARGET_IDS) {
            const r = results[id] || {};
            $('r-' + id).textContent = TARGET_LABEL[id] + ' sonda ' + fmtError(r.probe) + ' · host ' + fmtError(r.host);
        }
    }

    let sendTimer = 0;
    function sendTargets() {
        clearTimeout(sendTimer);
        sendTimer = setTimeout(() => { api('targets', { data: targetsText() }).catch(() => {}); }, 500);
    }

    // ----- disegno

    function colors() {
        const style = getComputedStyle(document.documentElement);
        return { probe: style.getPropertyValue('--probe').trim() || '#ff9800', host: style.getPropertyValue('--host').trim() || '#00bcd4' };
    }

    function draw() {
        const c = colors();
        const now = Date.now();
        ctx.clearRect(0, 0, canvas.width, canvas.height);
        ctx.lineCap = 'round';
        ctx.lineJoin = 'round';
        ctx.font = '14px system-ui, sans-serif';
        for (let i = strokes.length - 1; i >= 0; i--) if (now - strokes[i].born > FADE_MS) strokes.splice(i, 1);
        for (const s of strokes) {
            ctx.globalAlpha = Math.max(0.1, 1 - (now - s.born) / FADE_MS);
            if (s.kind === 'probe') {
                ctx.strokeStyle = c.probe;
                ctx.fillStyle = c.probe;
                ctx.lineWidth = 5;
                ctx.beginPath();
                s.pts.forEach((p, i) => (i ? ctx.lineTo(p[0], p[1]) : ctx.moveTo(p[0], p[1])));
                ctx.stroke();
                const last = s.pts[s.pts.length - 1];
                ctx.beginPath();
                ctx.arc(last[0], last[1], 9, 0, Math.PI * 2);
                ctx.fill();
            } else if (s.kind === 'label') {
                ctx.fillStyle = c.probe;
                ctx.fillText(s.text, Math.min(s.x + 14, canvas.width - 150), Math.max(16, s.y - 12));
            } else if (s.kind === 'ring') {
                ctx.strokeStyle = c.host;
                ctx.fillStyle = c.host;
                ctx.lineWidth = 4;
                ctx.beginPath();
                ctx.arc(s.x, s.y, s.r, 0, Math.PI * 2);
                ctx.stroke();
                if (s.text) ctx.fillText(s.text, s.x + s.r + 4, s.y);
            } else if (s.kind === 'host-line') {
                ctx.strokeStyle = c.host;
                ctx.lineWidth = 5;
                ctx.beginPath();
                ctx.moveTo(s.pts[0][0], s.pts[0][1]);
                ctx.lineTo(s.pts[1][0], s.pts[1][1]);
                ctx.stroke();
            } else if (s.kind === 'arrow') {
                ctx.strokeStyle = c.host;
                ctx.lineWidth = 6;
                ctx.beginPath();
                ctx.moveTo(s.from[0], s.from[1]);
                ctx.lineTo(s.to[0], s.to[1]);
                ctx.stroke();
                ctx.beginPath();
                ctx.arc(s.to[0], s.to[1], 8, 0, Math.PI * 2);
                ctx.fillStyle = c.host;
                ctx.fill();
            }
        }
        ctx.globalAlpha = 1;
        requestAnimationFrame(draw);
    }

    // ----- comunicazione con l'app

    async function poll() {
        if (polling || stopped) return;
        polling = true;
        try {
            const response = await api('poll', { since });
            if (!response.ok) throw new Error('HTTP ' + response.status);
            const data = await response.json();
            state = data.state;
            paintStatus(state);
            since = data.seq || since;
            for (const entry of data.entries) handle(entry);
        } catch (error) {
            $('stMonitor').textContent = 'Monitor: app non raggiungibile (' + error.message + ')';
            $('stMonitor').className = 'bad';
        } finally {
            polling = false;
            setTimeout(poll, 100);
        }
    }

    async function start() {
        try {
            const response = await api('start');
            state = await response.json();
            paintStatus(state);
        } catch (error) {
            $('stMonitor').textContent = 'Monitor: app non raggiungibile';
        }
        poll();
    }

    function clearAll() {
        strokes.length = 0;
        for (const k of Object.keys(live)) delete live[k];
        for (const id of TARGET_IDS) {
            delete results[id];
            $('t-' + id).classList.remove('done');
        }
        paintTargets();
        $('gSonda').textContent = 'sonda: -';
        $('gHost').textContent = 'host: -';
        $('gLatency').textContent = 'latenza sonda → host: -';
    }

    $('reset').addEventListener('click', async () => {
        clearAll();
        try { await api('reset'); } catch (e) { /* l'app non risponde: resta la pagina azzerata */ }
        toast('Azzerato');
    });

    $('restart').addEventListener('click', async () => {
        clearAll();
        since = 0;
        toast('Riavvio la sonda…');
        await start();
    });

    $('copy').addEventListener('click', async () => {
        let text = '';
        try {
            text = await (await api('report')).text();
        } catch (error) {
            toast('Rapporto non disponibile: ' + error.message);
            return;
        }
        let copied = false;
        try {
            await navigator.clipboard.writeText(text);
            copied = true;
        } catch (error) {
            const area = document.createElement('textarea');
            area.value = text;
            document.body.appendChild(area);
            area.select();
            try { copied = document.execCommand('copy'); } catch (e) { copied = false; }
            area.remove();
        }
        const lines = text.split('\n').length;
        if (copied) {
            toast('Report copiato (' + lines + ' righe), anche nel log WideTouchReport');
        } else {
            // Gli appunti non sono disponibili: il rapporto si legge qui e sta nel log
            const box = $('reportBox');
            box.textContent = text;
            box.hidden = false;
            box.onclick = () => { box.hidden = true; };
            toast('Copia non riuscita: il report è nel log WideTouchReport (tocca il riquadro per chiuderlo)');
        }
    });

    root.addEventListener('pagehide', () => {
        stopped = true;
        try { fetch('/api/touchtest/stop?t=' + encodeURIComponent(config.token), { keepalive: true }); } catch (e) { /* pagina chiusa */ }
    });
    root.addEventListener('resize', resizeCanvas);

    setLight();
    resizeCanvas();
    paintTargets();
    requestAnimationFrame(draw);
    start();
})(typeof window !== 'undefined' ? window : globalThis);
