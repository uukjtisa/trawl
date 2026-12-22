#!/usr/bin/env node
/**
 * The mechanical half of docs/design/TRAWL-STANDARD.md.
 *
 *   colours   no colour typed in as hex outside ui/theme
 *   sizes     no raw fontSize: the type scale
 *   corners   no raw RoundedCornerShape(N.dp): TrawlShape or the shape slots
 *   dialogs   Material dialogs and sheets are built in ui/component and nowhere else
 *   words     a button says what it does: no OK or Okay
 *   icons     Outlined icons only
 *
 * Today's debt is counted per file in check-standard.baseline.json. A count may fall, never rise.
 * A justified exception is written on the line it excuses:  // STANDARD OK: <reason>
 *
 *   node tools/check-standard.mjs                   check
 *   node tools/check-standard.mjs --selftest        prove every rule catches what it is for
 *   node tools/check-standard.mjs --write-baseline  lower the counts after paying debt off
 */
import { existsSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { join, relative } from "node:path";

const ROOT = join(import.meta.dirname, "..");
const UI = join(ROOT, "app/src/main/java/com/junkfood/seal/ui");
const BASELINE = join(import.meta.dirname, "check-standard.baseline.json");

const RULES = [
  { id: "colours", re: /\bColor\(0x/g, skip: /^theme\//, fix: "use a colour role or a token" },
  { id: "sizes", re: /\bfontSize\s*=\s*[\d.]+\.sp/g, skip: /^theme\//, fix: "use MaterialTheme.typography" },
  { id: "corners", re: /\bRoundedCornerShape\(\s*[\d.]+\.dp\s*\)/g, skip: /^theme\//, fix: "use TrawlShape or MaterialTheme.shapes" },
  { id: "dialogs", re: /(?<![\w.])(?:AlertDialog|BasicAlertDialog|Dialog|ModalBottomSheet)\(/g, skip: /^component\//, fix: "use SealDialog or a kit sheet" },
  { id: "words", re: /R\.string\.(?:ok|okay)\b/g, skip: /^$/, fix: "name the action on the button" },
  { id: "icons", re: /(?<!import androidx\.compose\.material\.)\bIcons\.(?:AutoMirrored\.)?(?:Filled|Rounded|Default|Sharp|TwoTone)\b/g, skip: /^$/, fix: "use Icons.Outlined" },
];

/** Comments blanked, line for line, so a rule never matches prose. Markers are read first. */
function strip(src) {
  return src
    .replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, " "))
    .replace(/(^|[^:"])\/\/[^\n]*/g, (m, a) => a + " ".repeat(m.length - a.length));
}

function scan(path, src) {
  const raw = src.split("\n");
  const code = strip(src).split("\n");
  const found = [];
  code.forEach((line, i) => {
    if (/^\s*import /.test(line)) return;
    const marker = /\/\/ STANDARD OK:(.*)/.exec(raw[i]);
    if (marker && marker[1].trim()) return;
    for (const r of RULES) {
      if (r.skip.test(path)) continue;
      for (const _ of line.matchAll(r.re)) found.push({ id: r.id, line: i + 1, fix: r.fix });
    }
  });
  return found;
}

function files(dir) {
  // The maker's About page follows its own contract, value for value, in every app of his.
  return readdirSync(dir, { withFileTypes: true, recursive: true })
    .filter((e) => e.isFile() && e.name.endsWith(".kt") && e.name !== "SignatureAbout.kt")
    .map((e) => join(e.parentPath ?? e.path, e.name));
}

function selftest() {
  const bad = {
    colours: "val a = Color(0xFF112233)",
    sizes: "Text(x, fontSize = 9.5.sp)",
    corners: "Modifier.clip(RoundedCornerShape(14.dp))",
    dialogs: "  AlertDialog(onDismissRequest = {})",
    words: "Text(stringResource(R.string.okay))",
    icons: "Icon(Icons.Filled.Add, null)",
  };
  const good = [
    "// Color(0xFF112233) in a comment",
    "import androidx.compose.material3.AlertDialog",
    "SealDialog(onDismissRequest = {})",
    "Modifier.clip(TrawlShape.Tile)",
    "Icon(Icons.Outlined.Add, null)",
    "val s = Color(0x99000000) // STANDARD OK: the system scrim",
    "Text(x, style = MaterialTheme.typography.bodyMedium)",
  ];
  let ok = true;
  for (const [id, src] of Object.entries(bad)) {
    if (!scan("page/X.kt", src).some((f) => f.id === id)) { ok = false; console.log(`SELFTEST ${id} missed: ${src}`); }
  }
  for (const src of good) {
    const f = scan("page/X.kt", src);
    if (f.length) { ok = false; console.log(`SELFTEST false alarm ${f[0].id}: ${src}`); }
  }
  if (scan("page/X.kt", "val s = Color(0x1) // STANDARD OK:").length === 0) { ok = false; console.log("SELFTEST a marker with no reason passed"); }
  console.log(ok ? "standard selftest ok" : "standard selftest FAILED");
  return ok;
}

if (process.argv.includes("--selftest")) process.exit(selftest() ? 0 : 1);

const now = {};
const where = {};
for (const f of files(UI)) {
  const path = relative(UI, f).replaceAll("\\", "/");
  for (const hit of scan(path, readFileSync(f, "utf8"))) {
    (now[path] ??= {})[hit.id] = (now[path][hit.id] ?? 0) + 1;
    (where[`${path} ${hit.id}`] ??= []).push(hit);
  }
}
const old = existsSync(BASELINE) ? JSON.parse(readFileSync(BASELINE, "utf8")) : null;
let failed = 0;
let lower = 0;
for (const path of new Set([...Object.keys(now), ...Object.keys(old ?? {})])) {
  for (const { id } of RULES) {
    const n = now[path]?.[id] ?? 0;
    const was = old?.[path]?.[id] ?? 0;
    if (old && n > was) {
      failed++;
      const hits = where[`${path} ${id}`];
      console.log(`FAIL ${id}  ${path}: ${n}, was ${was}. ${hits[0].fix}. Lines ${hits.map((h) => h.line).join(", ")}`);
    } else if (n < was) lower++;
  }
}
const total = Object.values(now).flatMap((o) => Object.values(o)).reduce((a, b) => a + b, 0);
if (!old || process.argv.includes("--write-baseline")) {
  if (failed) { console.log("Not written: a count went up."); process.exit(1); }
  const sorted = Object.fromEntries(Object.keys(now).sort().map((k) => [k, now[k]]));
  writeFileSync(BASELINE, JSON.stringify(sorted, null, 1) + "\n");
  console.log(`baseline written: ${total} known deviations`);
} else {
  if (lower) console.log(`${lower} count(s) can drop: run with --write-baseline`);
  console.log(`-- standard: ${failed} failure(s), ${total} known deviations`);
}
process.exit(failed ? 1 : 0);
