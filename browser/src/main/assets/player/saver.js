'use strict';
// Il salvaschermo: foto e video a carosello, un indirizzo scelto, oppure lo sfondo scuro, con ora, data e meteo sopra.
(function () {
    // La scelta dell'utente; in automatico riempie lo schermo, ma foto o video di forma molto diversa si vedono interi
    function objectFit(mode, width, height, screenWidth, screenHeight) {
        if (mode && mode !== 'auto') return mode;
        if (!width || !height || !screenWidth || !screenHeight) return 'cover';
        const ratio = (width / height) / (screenWidth / screenHeight);
        return ratio < 0.7 || ratio > 1.45 ? 'contain' : 'cover';
    }

    // L'ordine di un giro: quello di scelta, o mescolato senza ripetere subito l'ultimo mostrato
    function order(count, shuffle, last, random) {
        const list = Array.from({ length: count }, (_, i) => i);
        if (!shuffle) return list;
        for (let i = list.length - 1; i > 0; i--) {
            const j = Math.floor(random() * (i + 1));
            [list[i], list[j]] = [list[j], list[i]];
        }
        if (count > 1 && list[0] === last) list.push(list.shift());
        return list;
    }

    if (typeof module !== 'undefined') module.exports = { objectFit, order };
    if (typeof document === 'undefined') return;

    const config = JSON.parse(document.getElementById('config').textContent);
    const stage = document.getElementById('stage');
    const byId = (id) => document.getElementById(id);
    const interval = Math.max(5, config.interval) * 1000;
    let queue = [];
    let shown = -1;
    let failures = 0;
    let timer = 0;
    let zoomOut = false;

    // Il nuovo entra in dissolvenza sopra il vecchio, che poi si toglie
    function place(element) {
        const layer = document.createElement('div');
        layer.className = 'layer';
        layer.appendChild(element);
        stage.appendChild(layer);
        void layer.offsetWidth;
        layer.classList.add('on');
        const old = Array.from(stage.children).slice(0, -1);
        setTimeout(() => old.forEach((node) => node.remove()), 1500);
    }

    // Crea l'elemento e lo mostra solo quando è pronto: mai un lampo nero tra una foto e l'altra
    function create(kind, src, ready, failed, loop) {
        if (kind === 'image') {
            const img = new Image();
            img.onload = () => ready(img, img.naturalWidth, img.naturalHeight);
            img.onerror = failed;
            img.src = src;
            return;
        }
        const video = document.createElement('video');
        video.muted = !config.sound;
        video.autoplay = true;
        video.playsInline = true;
        video.loop = loop;
        video.preload = 'auto';
        video.addEventListener('loadeddata', () => ready(video, video.videoWidth, video.videoHeight), { once: true });
        video.addEventListener('error', failed, { once: true });
        video.src = src;
    }

    function next() {
        clearTimeout(timer);
        const items = config.items;
        if (!queue.length) queue = order(items.length, config.shuffle, shown, Math.random);
        shown = queue.shift();
        const item = items[shown];
        const alone = items.length === 1;
        if (item.kind === 'page') {
            // Una pagina in un riquadro: non si sa quando finisce, cambia a tempo
            failures = 0;
            showPage(item.src);
            if (!alone) timer = setTimeout(next, interval);
            return;
        }
        const isVideo = item.kind === 'video';
        const start = (src, retry) => create(item.kind, src, (element, width, height) => {
            failures = 0;
            element.style.objectFit = objectFit(config.fit, width, height, innerWidth, innerHeight);
            if (!isVideo) {
                element.style.setProperty('--zoom-time', (interval + 2000) + 'ms');
                if (alone) element.classList.add('alone');
                else if (zoomOut) element.classList.add('out');
                zoomOut = !zoomOut;
                if (!alone) timer = setTimeout(next, interval);
            } else if (!alone) {
                element.addEventListener('ended', next, { once: true });
            }
            place(element);
            if (isVideo) element.play().catch(() => {});
        }, () => {
            // La copia su disco non parte (solo l'inizio del file): si prova l'indirizzo vero
            if (retry) { retry(); return; }
            // Un file rovinato si salta; se non ne va nessuno resta lo sfondo scuro
            if (++failures < items.length) timer = setTimeout(next, 500);
        }, alone);
        start(item.src, item.fallback ? () => start(item.fallback, null) : null);
    }

    function showPage(src) {
        const frame = document.createElement('iframe');
        // Niente finestre né cambio della pagina del salvaschermo
        frame.setAttribute('sandbox', 'allow-scripts allow-same-origin allow-presentation');
        frame.setAttribute('allow', 'autoplay; encrypted-media');
        frame.src = src;
        place(frame);
    }

    const info = byId('info');
    function tick() {
        const now = new Date();
        byId('time').textContent = now.toLocaleTimeString(config.locale, { hour: 'numeric', minute: '2-digit', hour12: config.hour12 });
        byId('date').textContent = now.toLocaleDateString(config.locale, { weekday: 'long', day: 'numeric', month: 'long' });
    }

    async function loadWeather() {
        try {
            const w = await (await fetch('/api/saver/weather?t=' + encodeURIComponent(config.token))).json();
            byId('weather').hidden = !w.ok;
            if (!w.ok) return;
            byId('weatherPath').setAttribute('d', w.icon || '');
            byId('temp').textContent = w.temp + '°';
            byId('sky').textContent = w.text;
        } catch (e) { /* senza rete resta l'ora */ }
    }

    // La musica che suona sul telefono (con l'accesso alle notifiche): ogni pochi secondi, e sparisce se non suona niente
    async function loadMusic() {
        try {
            const m = await (await fetch('/api/saver/music?t=' + encodeURIComponent(config.token))).json();
            byId('music').hidden = !m.ok;
            if (!m.ok) return;
            byId('musicTitle').textContent = m.title;
            byId('musicSub').textContent = [m.artist, m.app].filter(Boolean).join(' · ');
        } catch (e) { /* resta com'era */ }
    }

    if (config.info !== 'none' || config.music) {
        info.hidden = false;
        // Senza altre informazioni, solo la musica
        byId('time').hidden = config.info === 'none';
        byId('date').hidden = config.info === 'time' || config.info === 'none';
        if (config.music) { loadMusic(); setInterval(loadMusic, 5000); }
        // Sullo sfondo scuro l'orologio sta al centro
        // Nel quadro strumenti (config.center) sempre in basso e al centro: non si sposta su e giù tra la pagina base e le foto
        if (config.center) info.classList.add('cockpit');
        else if (!config.items.length) info.classList.add('center');
        tick();
        setInterval(tick, 5000);
        // Si sposta di poco ogni minuto: sugli schermi OLED una scritta ferma per ore lascia l'ombra
        let step = 0;
        const spots = [[0, 0], [14, -8], [8, -18], [-6, -10]];
        setInterval(() => {
            step = (step + 1) % spots.length;
            info.style.transform = 'translate(' + spots[step][0] + 'px,' + spots[step][1] + 'px)';
        }, 60000);
        if (config.info === 'weather') {
            loadWeather();
            setInterval(loadWeather, 15 * 60 * 1000);
        }
    }

    if (config.items.length) next();
})();
