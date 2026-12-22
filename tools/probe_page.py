"""Can a hidden browser find the video on a page nothing else can read?

    python tools/probe_page.py URL [URL ...]      (or @file with one address a line)

It opens the page as Android's WebView would, presses play, and looks only at what
WebViewClient.shouldInterceptRequest can see: the address and the request headers. The answer's
type is NOT visible there, so every candidate is asked for again and has to prove itself.
yt-dlp gets the same page, because this route only earns its place where yt-dlp fails.
"""
import asyncio, json, pathlib, re, subprocess, sys, time
from urllib.parse import urlsplit
from playwright.async_api import async_playwright

sys.stdout.reconfigure(encoding="utf-8")
AGENT = (pathlib.Path(__file__).parent.parent / "app/src/main/assets/page_agent.js").read_text(encoding="utf-8")
UA = "Mozilla/5.0 (Linux; Android 12; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Mobile Safari/537.36"
LIST = re.compile(r"\.(m3u8|mpd)(\?|#|$)", re.I)
PIECE = re.compile(r"\.(ts|m4s|m4f|cmf[va]|aac|vtt|key|js|css|png|jpe?g|webp|gif|svg|woff2?|json|html?)(\?|#|$)", re.I)
FILE = re.compile(r"\.(mp4|m4v|webm|mov|m4a|mp3|ogg|oga|opus|flac|wav)(\?|#|$)", re.I)
# Answered with nothing, so that a player skips its ad and asks for the video itself.
AD = re.compile(r"doubleclick\.net|googlesyndication|googleadservices|2mdn\.net|imasdk\.googleapis|gvt1\.com|adnxs|moatads|spotx|teads|taboola|outbrain|amazon-adsystem|criteo|rubiconproject|pubmatic|freewheel|fwmrm|springserve|adsafeprotected|/vast[/.?]|/vpaid", re.I)
# Players yt-dlp knows by name. Their frame's address is all it needs.
EMBED = re.compile(r"^https://(www\.)?(youtube(-nocookie)?\.com/embed/[\w-]{11}|player\.vimeo\.com/video/\d+|streamable\.com/[eo]/\w+|players\.brightcove\.net/.*videoId=|cdn\.jwplayer\.com/players/|www\.facebook\.com/plugins/video|fast\.wistia\.(net|com)/embed/iframe)", re.I)
SECONDS = 28
# --unseen: what a page on no screen gets on a phone. Nothing is drawn, nothing is ever "visible".
UNSEEN = "--unseen" in sys.argv
BLIND = """
window.requestAnimationFrame = () => 1;
window.IntersectionObserver = class { constructor() {} observe() {} unobserve() {} disconnect() {} takeRecords() { return []; } };
Object.defineProperty(Document.prototype, 'visibilityState', { get: () => 'hidden', configurable: true });
Object.defineProperty(Document.prototype, 'hidden', { get: () => true, configurable: true });
"""


def kind(url, headers):
    if not url.startswith("http") or AD.search(url):
        return ""
    if LIST.search(url):
        return "list"
    if PIECE.search(url):
        return ""
    if FILE.search(url):
        return "file"
    # A player's own request: Chromium asks for media with a range from the start.
    return "file" if headers.get("range", "").startswith("bytes=0-") else ""


async def run(*cmd, timeout):
    p = await asyncio.create_subprocess_exec(*cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    try:
        out, err = await asyncio.wait_for(p.communicate(), timeout)
        return p.returncode, out.decode("utf-8", "replace"), err.decode("utf-8", "replace")
    except asyncio.TimeoutError:
        p.kill()
        return -1, "", "timed out"


async def prove(url, referer, cookie):
    head = f"Referer: {referer}\r\n" + (f"Cookie: {cookie}\r\n" if cookie else "")
    code, out, err = await run(
        "ffprobe", "-v", "error", "-user_agent", UA, "-headers", head, "-show_entries",
        "stream=codec_type,codec_name,height:format=duration,size", "-of", "json", url, timeout=20)
    if code:
        return {"ok": False, "why": (err.strip().splitlines() or ["?"])[-1][:90]}
    d = json.loads(out)
    s = d.get("streams", [])
    return {
        "ok": any(x["codec_type"] in ("video", "audio") for x in s),
        "seconds": float(d.get("format", {}).get("duration") or 0),
        "height": max([x.get("height") or 0 for x in s] or [0]),
        "audio": any(x["codec_type"] == "audio" for x in s),
    }


async def look(browser, page_url):
    ctx = await browser.new_context(user_agent=UA, viewport={"width": 412, "height": 892}, device_scale_factor=2, is_mobile=True, has_touch=True)
    await ctx.add_init_script((BLIND if UNSEEN else "") + AGENT)
    if UNSEEN:
        await ctx.route(re.compile(r"\.(png|jpe?g|webp|gif|avif)(\?|$)", re.I), lambda route: route.abort())
    await ctx.route(AD, lambda route: route.abort())
    page = await ctx.new_page()
    ctx.on("page", lambda p: asyncio.ensure_future(p.close()) if p != page else None)
    found, t0, taps, embeds = {}, time.time(), 0, []

    def note(r):
        k = kind(r.url, r.headers)
        key = r.url.split("?")[0]
        if k and key not in found:
            found[key] = {"url": r.url, "kind": k, "at": round(time.time() - t0, 1), "referer": r.headers.get("referer") or page_url}

    page.on("request", note)
    main, status, loud = None, None, 0
    try:
        r = await page.goto(page_url, wait_until="commit", timeout=20000)
        status = r and r.status
        settled = 0
        while time.time() - t0 < SECONDS:
            await asyncio.sleep(1.5)
            try:
                mains = [await f.evaluate("window.__trawl ? __trawl.main() : null") for f in page.frames[:12]]
                main = max([m for m in mains if m], key=lambda m: m["area"], default=main)
                loud = max(loud, sum([await f.evaluate("window.__trawl ? __trawl.loud() : 0") for f in page.frames[:12]]))
                playing = sum([await f.evaluate("window.__trawl ? __trawl.playing() : 0") for f in page.frames[:12]])
                if await page.evaluate("window.__trawl && __trawl.lost()"):
                    found.clear(); print("   lost: the page went to another video", page_url[:60], flush=True)
                    break
                if found and playing:
                    settled += 1
                    if settled > 2: break
                elif time.time() - t0 > 4 and taps < 6 and not playing:
                    for x, y in await page.evaluate("window.__trawl ? __trawl.spots() : []"):
                        await page.touchscreen.tap(x * 412, y * 892); taps += 1
                        await asyncio.sleep(0.8)
            except Exception:
                pass  # the page moved on under us
        title = await page.title()
        if not found: print("   stuck:", page_url[:60], await page.evaluate("window.__trawl && JSON.stringify(__trawl.state())"), flush=True)
    except Exception as e:
        title = f"({str(e).splitlines()[0][:80]})"
    page.remove_listener("request", note)
    embeds = list(dict.fromkeys(f.url for f in page.frames if EMBED.search(f.url)))[:2]
    good = []
    # The main player's own file first: it needs no guessing.
    order = sorted(found.values(), key=lambda c: (not (main and c["url"].split("?")[0] == main["src"].split("?")[0]), c["kind"] != "list", c["at"]))
    asked = order[:8]
    for c in asked:
        jar = "; ".join(f"{k['name']}={k['value']}" for k in await ctx.cookies(c["url"]))
        c.update(await prove(c["url"], c["referer"], jar))
        if c["ok"]: good.append(c)
    took = round(time.time() - t0)
    await ctx.close()
    return {"title": title[:70], "status": status, "main": main, "found": asked, "good": good, "embeds": embeds, "loud": loud, "taps": taps, "took": took}


async def ytdlp(url, referer=None):
    code, out, err = await run(sys.executable, "-m", "yt_dlp", "--no-playlist", "--skip-download", "--playlist-items", "1",
                               "--print", "%(extractor)s|%(duration)s|%(height)s", "--socket-timeout", "12", *(["--referer", referer] if referer else []), url, timeout=45)
    return ("OK " + (out.strip().splitlines() or ["?"])[0]) if code == 0 and out.strip() else "NO " + (err.strip().splitlines() or ["?"])[-1][:110]


async def one(browser, url, gate):
    async with gate:
        try:
            a = await asyncio.wait_for(look(browser, url), 110)
        except Exception as e:
            a = {"title": f"({type(e).__name__}: {str(e)[:60]})", "status": None, "main": None, "found": [], "good": [], "embeds": [], "taps": 0, "took": 0}
        b = await ytdlp(url)
    m = a["main"]

    def rank(c):
        own = m and c["url"].split("?")[0] == m["src"].split("?")[0]
        same = m and m["seconds"] > 0 and abs(c["seconds"] - m["seconds"]) < 1.5
        return (not own, not same, -min(c["seconds"], 1e6), -c["height"])

    good = sorted(a["good"], key=rank)
    for e in a["embeds"] if not good else []:
        x = await ytdlp(e, url)
        print(f"   embed {e[:80]} -> {x}")
        if x.startswith("OK"): good.append({"kind": "embed", "seconds": 0, "height": 0, "audio": True, "at": 0, "url": e, "ok": True})
    print(f"\n## {url}\n   {a['title']!r}  http {a['status']}  {a['took']}s  {a['taps']} taps  {'HEARD' if a.get('loud') else 'silent'}")
    if m: print(f"   player: {m['count']} on the page, main {m['seconds']:.0f}s {m['src'][:60]}")
    for c in good[:4]:
        print(f"   FOUND {c['kind']} {c['seconds']:.0f}s {c['height']}p audio={c['audio']} after {c['at']}s  {urlsplit(c['url']).netloc}{urlsplit(c['url']).path[-50:]}")
    for c in [c for c in a["found"] if not c["ok"]][:3]:
        print(f"   not   {c['kind']} {c.get('why', 'no picture or sound')}  {urlsplit(c['url']).netloc}")
    print(f"   yt-dlp: {b}", flush=True)
    return url, bool(good), b.startswith("OK")


async def main():
    urls = []
    for a in [a for a in sys.argv[1:] if a != "--unseen"]:
        urls += [l.strip() for l in open(a[1:], encoding="utf-8") if l.strip() and l[0] != "#"] if a[0] == "@" else [a]
    gate = asyncio.Semaphore(3)
    async with async_playwright() as p:
        # Real Chrome: the test build has no H.264, so its players give up on most videos.
        b = await p.chromium.launch(channel="chrome", headless=True, args=["--autoplay-policy=no-user-gesture-required", "--mute-audio"])
        res = await asyncio.gather(*[one(b, u, gate) for u in urls])
        await b.close()
    both = sum(s and y for _, s, y in res); only = [u for u, s, y in res if s and not y]
    print(f"\n== {len(res)} pages: hidden browser {sum(s for _, s, _ in res)}, yt-dlp {sum(y for *_, y in res)}, both {both}, ONLY hidden browser {len(only)}, neither {sum(not s and not y for _, s, y in res)}")
    for u in only: print("   only here:", u)


asyncio.run(main())
