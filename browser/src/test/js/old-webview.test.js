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
