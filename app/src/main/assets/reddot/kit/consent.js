// RedDot · Copyright (C) 2026 Niccc2007 · GPL-3.0-only with additional terms (ADDITIONAL-TERMS.md)
// "Ask everyone first": the reminder a call recording starts with, and where
// the law of a country can be read. RedDot never says whether recording is
// allowed: it names the place to look, and what is done is the user's choice.

const PAGE = 'https://en.wikipedia.org/wiki/Telephone_call_recording_laws';

// The countries that page has a section for (checked 2026-12-19), each with
// the clocks that tell a computer is there. A name that needs one gets "the".
const ZONES = {
  Australia: /^Australia\//,
  Canada: /^(Canada\/|America\/(Toronto|Vancouver|Edmonton|Winnipeg|Halifax|St_Johns|Regina|Montreal|Moncton|Whitehorse|Yellowknife|Iqaluit|Glace_Bay|Goose_Bay|Thunder_Bay|Nipigon|Rainy_River|Rankin_Inlet|Resolute|Swift_Current|Cambridge_Bay|Inuvik|Dawson|Dawson_Creek|Fort_Nelson|Creston|Atikokan|Blanc-Sablon)$)/,
  'Czech Republic': /^Europe\/Prague$/,
  Denmark: /^Europe\/Copenhagen$/,
  Finland: /^Europe\/(Helsinki|Mariehamn)$/,
  Germany: /^Europe\/(Berlin|Busingen)$/,
  India: /^Asia\/(Kolkata|Calcutta)$/,
  Ireland: /^Europe\/Dublin$/,
  Italy: /^Europe\/Rome$/,
  Latvia: /^Europe\/Riga$/,
  Netherlands: /^Europe\/Amsterdam$/,
  'New Zealand': /^Pacific\/(Auckland|Chatham)$/,
  Philippines: /^Asia\/(Manila|Singapore)$/, // see SHARED
  Poland: /^Europe\/Warsaw$/,
  Romania: /^Europe\/Bucharest$/,
  'South Korea': /^Asia\/Seoul$/,
  Sweden: /^Europe\/Stockholm$/,
  Taiwan: /^Asia\/Taipei$/,
  Turkey: /^(Europe|Asia)\/Istanbul$/,
  'United Kingdom': /^Europe\/(London|Belfast|Jersey|Guernsey|Isle_of_Man)$/,
  'United States': /^(US\/|America\/(New_York|Chicago|Denver|Los_Angeles|Phoenix|Anchorage|Detroit|Boise|Juneau|Sitka|Nome|Adak|Menominee|Metlakatla|Yakutat|Indiana\/.+|Kentucky\/.+|North_Dakota\/.+)$|Pacific\/Honolulu$)/,
};
// Windows has one clock for several countries, and unless its region setting
// says otherwise the browser is told the first of them: a computer in Manila
// reports Singapore (neither it nor Malaysia has a section on the page), one
// in Rome may report Berlin. There the browser's language is asked first.
const SHARED = /^(Asia\/Singapore|Europe\/(Berlin|Paris|Budapest|Warsaw|Kiev|Kyiv|Bucharest))$/;
const WITH_THE = new Set(['Czech Republic', 'Netherlands', 'Philippines', 'United Kingdom', 'United States']);
const REGIONS = { AU: 'Australia', CA: 'Canada', CZ: 'Czech Republic', DK: 'Denmark', FI: 'Finland', DE: 'Germany', IN: 'India', IE: 'Ireland', IT: 'Italy', LV: 'Latvia', NL: 'Netherlands', NZ: 'New Zealand', PH: 'Philippines', PL: 'Poland', RO: 'Romania', KR: 'South Korea', SE: 'Sweden', TW: 'Taiwan', TR: 'Turkey' };

export const OTHER = 'Another country';
export const COUNTRIES = [...Object.keys(ZONES), OTHER];

// A first guess, made on this computer alone: its time zone, else a language
// set for a country (not en-US or en-GB, which are set everywhere). It can be
// wrong, so it is always shown beside a way to change it.
export function guessCountry(zone = Intl.DateTimeFormat().resolvedOptions().timeZone, languages = globalThis.navigator?.languages || []) {
  const byZone = Object.keys(ZONES).find((c) => ZONES[c].test(zone || ''));
  if (byZone && !SHARED.test(zone)) return byZone;
  for (const l of languages) {
    if (/^(fil|tl)\b/i.test(l)) return 'Philippines';
    const region = /-([A-Z]{2})$/i.exec(l)?.[1]?.toUpperCase();
    if (REGIONS[region]) return REGIONS[region];
    if (region === 'SG' || region === 'MY') return OTHER;
  }
  return byZone || OTHER;
}

export const countryOf = (settings) => (COUNTRIES.includes(settings?.call?.country) ? settings.call.country : guessCountry());
export const lawUrl = (country) => (country === OTHER ? PAGE : `${PAGE}#${country.replace(/ /g, '_')}`);
export const lawText = (country) => (country === OTHER ? 'See the law by country' : `See the law for ${WITH_THE.has(country) ? 'the ' : ''}${country}`);

// ------------------------------------------------------------ the box
//
// One box for the dock and the hub. Open until I agree is pressed, once ever;
// one line after that, on every call, and it never stands in the way again.

export function askFirst({ onAgree, onCountry }) {
  const box = document.createElement('div');
  box.className = 'askfirst';
  const options = COUNTRIES.map((c) => `<option>${c}</option>`).join('');
  box.innerHTML =
    '<div class="line short"><b>Ask everyone first</b><a class="law" target="_blank" rel="noopener"></a></div>' +
    '<div class="fold"><div>' +
    '<div class="line"><b>Ask everyone in the call before you record.</b></div>' +
    `<div class="laws"><select class="select" aria-label="Your country" title="Guessed from this computer’s time zone. Change it if it’s wrong.">${options}</select><a class="law" target="_blank" rel="noopener"></a></div>` +
    '<div class="sub">What you record, and whether you may, is up to you and not RedDot.</div>' +
    '<button class="btn small acc agree">I agree</button>' +
    '</div></div>';
  const sel = box.querySelector('select');
  sel.onchange = () => onCountry(sel.value);
  box.querySelector('.agree').onclick = () => onAgree();
  const [long, short] = box.querySelectorAll('a.law');
  box.paint = (settings) => {
    const c = countryOf(settings);
    box.classList.toggle('agreed', !!settings.call.agreed);
    if (document.activeElement !== sel) sel.value = c;
    for (const a of [long, short]) if (a.href !== lawUrl(c)) a.href = lawUrl(c);
    long.textContent = `${lawText(c)} ↗`;
    short.textContent = `${c === OTHER ? lawText(c) : 'See the law'} ↗`;
  };
  return box;
}
