// Packs uBlock Origin's scriptlets and stand-ins (GPL-3.0) the way native/shield reads them.
// The result is app/src/main/assets/shield_scripts.json, which is committed.
//
//   node tools/build_shield_scripts.mjs <folder of an unpacked uBlock release>
import { readFileSync, writeFileSync } from 'node:fs';
import { join, resolve, dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const root = process.argv[2];
if (!root) throw new Error('say where uBlock is');
const from = (p) => import(pathToFileURL(resolve(root, 'src/js', p)).href);
const base64 = (x) => Buffer.from(x).toString('base64');
const list = (x) => (x === undefined ? [] : Array.isArray(x) ? x : [x]);
const TRUSTED = 1;
const out = [];

const { builtinScriptlets } = await from('resources/scriptlets.js');
for (const s of builtinScriptlets) {
  out.push({
    name: s.name,
    aliases: list(s.aliases),
    kind: { mime: s.name.endsWith('.fn') ? 'fn/javascript' : 'application/javascript' },
    content: base64(s.fn.toString()),
    dependencies: list(s.dependencies),
    ...(s.requiresTrust ? { permission: TRUSTED } : {}),
  });
}

const MIME = { js: 'application/javascript', gif: 'image/gif', png: 'image/png', html: 'text/html', txt: 'text/plain', xml: 'text/xml', mp3: 'audio/mp3', mp4: 'video/mp4', json: 'application/json', css: 'text/css' };
const { default: standIns } = await from('redirect-resources.js');
for (const [name, about] of standIns) {
  // These only work as pages of the extension itself.
  if (about.params || name === 'click2load.html') continue;
  const mime = MIME[name.split('.').pop()] ?? 'text/plain';
  out.push({ name, aliases: list(about.alias), kind: { mime }, content: base64(readFileSync(join(root, 'src/web_accessible_resources', name))) });
}

const names = new Set();
for (const r of out) for (const n of [r.name, ...r.aliases]) {
  if (names.has(n)) console.error('twice:', n);
  names.add(n);
}
const to = join(dirname(fileURLToPath(import.meta.url)), '../app/src/main/assets/shield_scripts.json');
writeFileSync(to, JSON.stringify(out));
console.log(out.length, 'resources,', Math.round(JSON.stringify(out).length / 1024), 'KB');
