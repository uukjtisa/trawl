#!/usr/bin/env node
// NEW FILE (Trawl project, 2026-12-23). Puts RedDot into the app: its own files as they are, and its
// page agent joined into one script, since a page's security rules would stop it loading in parts.
//
//   node tools/build_reddot.mjs --reddot <checkout>/extension --esbuild <dir with node_modules/esbuild>
import { cpSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync, statSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const arg = (name) => {
  const i = process.argv.indexOf(`--${name}`);
  if (i < 0) throw new Error(`Say where: --${name} <path>`);
  return resolve(process.argv[i + 1]);
};
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const from = arg('reddot');
const { build } = createRequire(join(arg('esbuild'), 'x.js'))('esbuild');
const own = join(root, 'native/reddot');
const out = join(root, 'app/src/main/assets/reddot');

rmSync(out, { recursive: true, force: true });
mkdirSync(out, { recursive: true });
for (const d of ['background', 'dock', 'sink', 'kit', 'vendor', 'icons']) cpSync(join(from, d), join(out, d), { recursive: true });
// The worker reads a recording's timeline with the page agent's own arithmetic.
mkdirSync(join(out, 'content'));
for (const f of readdirSync(join(from, 'content'))) if (/\.js$/.test(f)) cpSync(join(from, 'content', f), join(out, 'content', f));
rmSync(join(out, 'vendor/signature-about'), { recursive: true, force: true });
for (const f of ['LICENSE', 'ADDITIONAL-TERMS.md']) cpSync(join(from, '..', f), join(out, f));

const { version } = JSON.parse(readFileSync(join(from, 'manifest.json'), 'utf8'));
cpSync(join(own, 'host.js'), join(out, 'host.js'));
writeFileSync(join(out, 'worker.html'), `<!doctype html>
<meta charset="utf-8"><title>RedDot - Trawl</title><body>
<script>window.TRAWL_ROLE = 'worker'; window.REDDOT_VERSION = '${version}';</script>
<script src="host.js"></script>
<script type="module">import './background/service-worker.js'; window.TRAWL_READY();</script>
`);
const change = (file, pairs) => {
  let s = readFileSync(join(out, file), 'utf8');
  for (const [a, b] of pairs) {
    if (s.split(a).length !== 2) throw new Error(`${file}: expected once: ${a}`);
    s = s.replace(a, b);
  }
  writeFileSync(join(out, file), s);
};
const first = (v) => `<script>window.REDDOT_VERSION = '${v}';</script>\n  <script src="../host.js"></script>\n  `;
change('dock/dock.html', [
  ['<script type="module" src="dock.js"></script>', `${first(version)}<link rel="stylesheet" href="../trawl.css">\n  <script type="module" src="dock.js"></script>\n  <script type="module" src="../dock-trawl.js"></script>`],
  ['<meta charset="utf-8">', '<meta charset="utf-8">\n  <meta name="viewport" content="width=device-width, initial-scale=1">'],
  ['<span class="title">RedDot</span>', '<span class="title">RedDot - Trawl</span>'],
]);
// Which video a card stands for, for the mini player.
change('dock/dock.js', [["  e.root = el('div', { className: 'card' });", "  e.root = el('div', { className: 'card' });\n  e.root.trawlModel = () => e.model;"]]);
cpSync(join(own, 'dock-trawl.js'), join(out, 'dock-trawl.js'));
const sink = readFileSync(join(out, 'sink/sink.html'), 'utf8');
writeFileSync(join(out, 'sink/sink.html'), sink.replace(/<script type="module"/, `<script src="../host.js"></script>\n<script type="module"`));
cpSync(join(own, 'trawl.css'), join(out, 'trawl.css'));

const swap = { 'dock-host.js': join(own, 'dock-host.js'), 'pipe.js': join(own, 'pipe.js') };
const got = await build({
  entryPoints: [join(own, 'page.js')],
  bundle: true,
  format: 'iife',
  minify: true,
  legalComments: 'none',
  target: 'chrome100',
  outfile: join(out, 'page.js'),
  metafile: true,
  banner: { js: '// RedDot, Copyright (C) 2026 Niccc2007, GPL-3.0-only with additional terms. Modified for Trawl: built by tools/build_reddot.mjs.' },
  plugins: [{
    name: 'trawl',
    setup(b) {
      b.onResolve({ filter: /^\.\.\/\.\.\/extension\// }, (a) => ({ path: join(from, a.path.slice('../../extension/'.length)) }));
      b.onResolve({ filter: /\/(dock-host|pipe)\.js$/ }, (a) => (a.importer.startsWith(from) ? { path: swap[a.path.split('/').pop()] } : null));
      // RedDot's files say `chrome`; here that is page.js's own.
      b.onLoad({ filter: /\.js$/ }, (a) => {
        if (!a.path.startsWith(from)) return null;
        const src = readFileSync(a.path, 'utf8').replace(/globalThis\.chrome\b/g, 'chrome');
        if (!/\bchrome[.?]/.test(src)) return { contents: src };
        return { contents: `import { chrome } from ${JSON.stringify(join(own, 'page.js'))};\n${src}` };
      });
    },
  }],
});
const size = (d) => readdirSync(d, { withFileTypes: true }).reduce((n, e) => n + (e.isDirectory() ? size(join(d, e.name)) : statSync(join(d, e.name)).size), 0);
console.log(`RedDot ${version}: ${Math.round(size(out) / 1024)} KB, page agent ${Math.round(statSync(join(out, 'page.js')).size / 1024)} KB from ${Object.keys(got.metafile.inputs).length} files -> ${relative(root, out)}`);
