// Le WebView vecchie (stereo Android 8) non aggiornate: una sintassi che non conoscono ferma tutto lo script (la lista della
// radio non compariva) e uno stile che non conoscono viene saltato (video di misura zero: si sentiva solo l'audio).
const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');

const assets = path.join(__dirname, '../../main/assets');
const files = fs.readdirSync(assets, { recursive: true })
    .filter((name) => /\.(js|css|html)$/.test(name) && !/[\\/]lib[\\/]/.test(name));

function offenders(extension, pattern) {
    return files.filter((name) => name.endsWith(extension) && pattern.test(fs.readFileSync(path.join(assets, name), 'utf8')));
}

test('niente ?. né ?? negli script delle pagine', () => {
    assert.deepStrictEqual(offenders('.js', /[\w)\]]\?\.[A-Za-z_([]| \?\?=? /), []);
});

test('niente inset negli stili', () => {
    assert.deepStrictEqual(offenders('.css', /(?<![-\w])inset:/).concat(offenders('.html', /(?<![-\w])inset:/)), []);
});

test('niente separatori numerici (20_000) negli script delle pagine', () => {
    assert.deepStrictEqual(offenders('.js', /(?<![\w.#'"-])\d+_\d{3}\b/), []);
});

test('niente ?. negli script scritti nel codice Kotlin', () => {
    const java = path.join(__dirname, '../../main/java');
    const bad = fs.readdirSync(java, { recursive: true }).filter((name) => name.endsWith('.kt'))
        .filter((name) => /(document|window)\b[^\n]*[\w)\]]\?\.[A-Za-z_([]/.test(
            (fs.readFileSync(path.join(java, name), 'utf8').match(/"""[\s\S]*?"""|evaluateJavascript\(\s*"[^"\n]*"/g) || [])
                .join('\n').replace(/\$\{[^}\n]*\}/g, '0')));
    assert.deepStrictEqual(bad, []);
});

test('le pagine che usano matchAll o replaceChildren caricano prima compat.js', () => {
    const missing = files.filter((name) => name.endsWith('.html')).filter((name) => {
        const html = fs.readFileSync(path.join(assets, name), 'utf8');
        const scripts = [...html.matchAll(/<script src="\/?([\w-]+\.js)"/g)].map((match) => match[1]);
        const needs = scripts.filter((script) => script !== 'compat.js').some((script) => {
            const file = path.join(assets, path.dirname(name), script);
            return fs.existsSync(file) && /\.(matchAll|replaceChildren)\(/.test(fs.readFileSync(file, 'utf8'));
        });
        return needs && !(scripts[0] && scripts.indexOf('compat.js') >= 0);
    });
    assert.deepStrictEqual(missing, []);
});
