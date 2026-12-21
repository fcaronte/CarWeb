// Impostazioni come pagina (assets/player/settings.js): i testi con i numeri, le condizioni delle righe, i passi di - e +,
// le voci delle scelte e l'elenco dei tasti della sidebar (cosa cambia toccandone uno).
// node --test browser/src/test/js/settings.test.js
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
require('../../main/assets/player/settings.js');

const { fmt, holds, visible, stepped, optionsOf, selectedLabel, shownIds, toggled, moved } = globalThis.AABSettings;

const list = () => [
    { id: 'home', on: true, essential: true },
    { id: 'back', on: true },
    { id: 'reload', on: true },
    { id: 'share', on: false },
    { id: 'exit', on: false }
];

test('i tasti mostrati, nell\'ordine in cui compaiono', () => {
    assert.deepEqual(shownIds(list()), ['home', 'back', 'reload']);
});

test('spegnere un tasto lo manda tra i nascosti, e gli altri restano come stavano', () => {
    const next = toggled(list(), 'back');
    assert.deepEqual(shownIds(next), ['home', 'reload']);
    assert.equal(next.find((item) => item.id === 'back').on, false);
    assert.equal(next.length, 5);
});

test('accendere un tasto lo mette in fondo a quelli mostrati', () => {
    const next = toggled(list(), 'exit');
    assert.deepEqual(shownIds(next), ['home', 'back', 'reload', 'exit']);
});

test('Home non si spegne', () => {
    const before = list();
    assert.deepEqual(toggled(before, 'home'), before);
    assert.deepEqual(shownIds(toggled(before, 'home')), ['home', 'back', 'reload']);
});

test('un tasto che non c\'è non cambia niente', () => {
    const before = list();
    assert.deepEqual(toggled(before, 'sconosciuto'), before);
});

test('spostare scambia con il vicino e si ferma ai bordi', () => {
    assert.deepEqual(shownIds(moved(list(), 'back', 1)), ['home', 'reload', 'back']);
    assert.deepEqual(shownIds(moved(list(), 'reload', -1)), ['home', 'reload', 'back']);
    assert.deepEqual(shownIds(moved(list(), 'home', -1)), ['home', 'back', 'reload']);
    assert.deepEqual(shownIds(moved(list(), 'reload', 1)), ['home', 'back', 'reload']);
});

test('un tasto nascosto non si sposta, e gli altri nascosti restano in fondo', () => {
    const before = list();
    assert.deepEqual(moved(before, 'share', -1), before);
    const next = moved(before, 'back', 1);
    assert.deepEqual(next.map((item) => item.id), ['home', 'reload', 'back', 'share', 'exit']);
});

// --- Testi con i numeri: arrivano come sono nelle risorse di Android ---

test('i testi con il numero: %d, %1$d e il % scritto %%', () => {
    assert.equal(fmt('Schede da precaricare: %d', 4), 'Schede da precaricare: 4');
    assert.equal(fmt('%1$d dB', 12), '12 dB');
    assert.equal(fmt('Zoom: %d%%', 75), 'Zoom: 75%');
    assert.equal(fmt('%1$s: %2$s', 'Microfono', 'Consentito'), 'Microfono: Consentito');
    assert.equal(fmt('%2$s - %1$s', 'a', 'b'), 'b - a');
});

test('un segnaposto senza valore resta com\'è, e un testo senza segnaposto non cambia', () => {
    assert.equal(fmt('Cache (%s)'), 'Cache (%s)');
    assert.equal(fmt('Solo testo', 1, 2), 'Solo testo');
});

// --- Condizioni delle righe ---

test('una condizione vale se il valore è quello (o non è quello)', () => {
    const values = { force_theme: '1', adblock_list: 'custom' };
    assert.equal(holds({ k: 'force_theme', eq: '1' }, values), true);
    assert.equal(holds({ k: 'force_theme', eq: '0' }, values), false);
    assert.equal(holds({ k: 'adblock_list', ne: 'custom' }, values), false);
    assert.equal(holds({ k: 'adblock_list', ne: 'altra' }, values), true);
    // Un valore che non c'è non è mai quello cercato
    assert.equal(holds({ k: 'assente', eq: '1' }, values), false);
    assert.equal(holds({ k: 'assente', ne: '1' }, values), true);
});

test('una riga si mostra solo se tutte le sue condizioni valgono', () => {
    const values = { adblock: '1', adblock_list: 'custom' };
    assert.equal(visible(undefined, values), true);
    assert.equal(visible([], values), true);
    assert.equal(visible([{ k: 'adblock', eq: '1' }, { k: 'adblock_list', eq: 'custom' }], values), true);
    assert.equal(visible([{ k: 'adblock', eq: '1' }, { k: 'adblock_list', eq: 'altra' }], values), false);
});

// --- − e + ---

test('un passo di - o + resta dentro i limiti', () => {
    assert.equal(stepped(50, 1, 25, 150, 5), 55);
    assert.equal(stepped(50, -1, 25, 150, 5), 45);
    assert.equal(stepped(25, -1, 25, 150, 5), 25);
    assert.equal(stepped(150, 1, 25, 150, 5), 150);
    assert.equal(stepped(0, 1, 0, 15, 1), 1);
    // Il massimo lo può dare l'app (i tasti mostrati): 3 tasti, al massimo 3 visibili
    assert.equal(stepped(3, 1, 1, 3, 1), 3);
});

// --- Voci delle scelte ---

test('le voci di una scelta: quelle dello schema o quelle dell\'app', () => {
    const fixed = { options: [['a', 'Uno'], ['b', 'Due']] };
    const dynamic = { optionsData: 'lista' };
    const data = { lista: [['x', 'Ics']] };
    assert.deepEqual(optionsOf(fixed, data), [['a', 'Uno'], ['b', 'Due']]);
    assert.deepEqual(optionsOf(dynamic, data), [['x', 'Ics']]);
    assert.deepEqual(optionsOf(dynamic, {}), []);
});

test('il testo della voce scelta, o la prima se il valore non c\'è più', () => {
    const options = [['a', 'Uno'], ['b', 'Due']];
    assert.equal(selectedLabel(options, 'b'), 'Due');
    assert.equal(selectedLabel(options, 'zzz'), 'Uno');
    assert.equal(selectedLabel([], 'a'), '');
});

const { search } = globalThis.AABSettings;

const sections = [
    { id: 'general', title: 'Generali', cards: [
        { rows: [
            { type: 'switch', label: 'Modalità città', desc: 'Strade' },
            { type: 'choice', label: 'Motore di ricerca', options: [['g', 'Google'], ['d', 'DuckDuckGo']] },
            { type: 'switch', label: 'Nascosta google', showIf: [{ k: 'x', eq: '1' }] }
        ] }
    ] },
    { id: 'youtube', title: 'YouTube', cards: [
        { rows: [
            { type: 'heading', label: 'Pubblicità' },
            { type: 'switch', label: 'Salta le parti' },
            { type: 'group', id: 'g', label: 'Tasti', rows: [{ type: 'switch', label: 'Condividi' }] }
        ] }
    ] }
];

const labels = (query) => search(sections, {}, {}, query).flatMap((s) => s.cards.flatMap((c) => c.rows.map((r) => r.label)));

test('la ricerca ignora maiuscole e accenti', () => {
    assert.deepEqual(labels('CITTA'), ['Modalità città']);
});

test('trova anche le voci di una scelta, non le righe che nessuna riga può accendere', () => {
    assert.deepEqual(labels('google'), ['Motore di ricerca']);
});

test('una riga nascosta da un\'altra opzione si trova, e dice cosa accendere prima', () => {
    const hidden = [{ id: 's', title: 'Diretta', cards: [{ rows: [
        { type: 'switch', key: 'direct_mode', label: 'Modalità diretta' },
        { type: 'switch', label: 'Lettura messaggi', showIf: [{ k: 'direct_mode', eq: '1' }] },
        { type: 'group', id: 'g', label: 'Avanzate', showIf: [{ k: 'direct_mode', eq: '1' }], rows: [
            { type: 'switch', label: 'Codec', showIf: [{ k: 'dev', eq: '1' }] },
            { type: 'switch', key: 'dev', label: 'Sviluppo' },
        ] },
    ] }] }];
    const rows = (values, query) => search(hidden, values, {}, query).flatMap((s) => s.cards.flatMap((c) => c.rows));
    const off = rows({ direct_mode: '0', dev: '0' }, 'lettura');
    assert.deepEqual(off.find((r) => r.label === 'Lettura messaggi').needs, ['Modalità diretta']);
    assert.equal(rows({ direct_mode: '1' }, 'lettura')[0].needs, undefined);
    // la riga che la accende compare sopra, per farlo subito
    assert.deepEqual(search(hidden, { direct_mode: '0', dev: '0' }, {}, 'lettura').flatMap((s) => s.cards.flatMap((c) => c.rows.map((r) => r.label))), ['Modalità diretta', 'Lettura messaggi']);
    // dentro un gruppo nascosto: servono entrambe, quella del gruppo e la sua (la seconda è nel gruppo, accendibile dopo la prima)
    const deep = rows({ direct_mode: '0', dev: '0' }, 'codec');
    assert.deepEqual(deep.find((r) => r.label === 'Codec').needs, ['Modalità diretta', 'Sviluppo']);
    // se la riga che accende è già tra i risultati non si ripete
    assert.equal(rows({ direct_mode: '0', dev: '0' }, 'diretta').filter((r) => r.label === 'Modalità diretta').length, 1);
});

test('il nome di una sezione porta tutte le sue righe', () => {
    assert.deepEqual(labels('youtube'), ['Pubblicità', 'Salta le parti', 'Tasti']);
});

test('una riga trovata si porta il suo titoletto, e da un gruppo esce da sola', () => {
    assert.deepEqual(labels('salta'), ['Pubblicità', 'Salta le parti']);
    assert.deepEqual(labels('condividi'), ['Pubblicità', 'Condividi']);
});

test('tutte le parole devono esserci; niente scritto, niente risultati', () => {
    assert.deepEqual(labels('motore xyz'), []);
    assert.deepEqual(labels('  '), []);
});

test('aggiungi un\'app: senza testo le app fuori dall\'elenco, cercando anche quelle già dentro', () => {
    const apps = [
        { id: 'a', label: 'WhatsApp', on: true, shown: true },
        { id: 'b', label: 'Banca', on: false, shown: false },
        { id: 'c', label: 'Meteo', on: false, shown: false },
    ];
    const ids = (query) => globalThis.AABSettings.pickable(apps, query).map((app) => app.id);
    assert.deepEqual(ids(''), ['b', 'c']);
    assert.deepEqual(ids('what'), ['a']);
    assert.deepEqual(ids('a'), ['a', 'b']);
});

test('lo stato davanti a una descrizione si chiude con il suo punto', () => {
    const { splitStatus } = globalThis.AABSettings;
    assert.deepEqual(splitStatus('Permesso non dato\nPermette ai tasti…'), ['Permesso non dato.', 'Permette ai tasti…']);
    assert.deepEqual(splitStatus('Permessi concessi.\nCon due permessi'), ['Permessi concessi.', 'Con due permessi']);
    assert.deepEqual(splitStatus('已授予权限\n说明'), ['已授予权限。', '说明']);
    assert.equal(splitStatus('Una descrizione normale'), null);
});
