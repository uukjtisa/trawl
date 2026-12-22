#!/usr/bin/env python3
"""Probe X/Twitter resolution the same way the app does.

This is the reference implementation of what TwitterCdn.kt performs on-device. It exists so that
when a download fails you can tell, in seconds, whether X changed or Trawl did:

    python tools/probe_twitter.py 1491475671058681863          # a NASA post, safe to re-run
    python tools/probe_twitter.py <any restricted post id>     # falls through to tier 2

Standard library only, so it runs anywhere with Python 3.8+.

See tools/README.md for the line-by-line mapping to the Kotlin.
"""
import json
import re
import sys
import urllib.parse
import urllib.request

# Usernames and captions are routinely non-ASCII, and a Windows console defaults to a codepage
# that cannot encode them -- so printing a result would crash the probe on the platform most
# likely to be running it. Replace rather than raise: a mangled character is a cosmetic problem,
# a traceback in a diagnostic tool is not.
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
)

# The public bearer x.com's own web page ships. It identifies the site, not a person.
BEARER = (
    "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"
)
QUERY = "https://x.com/i/api/graphql/2ICDjqPd81tulZcYrtpTuQ/TweetResultByRestId"
ON = """
creator_subscriptions_tweet_preview_api_enabled
tweetypie_unmention_optimization_enabled
responsive_web_edit_tweet_api_enabled
graphql_is_translatable_rweb_tweet_is_translatable_enabled
view_counts_everywhere_api_enabled
longform_notetweets_consumption_enabled
freedom_of_speech_not_reach_fetch_enabled
standardized_nudges_misinfo
tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled
longform_notetweets_rich_text_read_enabled
longform_notetweets_inline_media_enabled
responsive_web_graphql_exclude_directive_enabled
responsive_web_graphql_timeline_navigation_enabled
""".split()
OFF = """
responsive_web_twitter_article_tweet_consumption_enabled
tweet_awards_web_tipping_enabled
verified_phone_label_enabled
responsive_web_media_download_video_enabled
responsive_web_graphql_skip_user_profile_image_extensions_enabled
responsive_web_enhance_cards_enabled
""".split()

STATUS = re.compile(
    r"https?://(?:[\w.-]+\.)?(?:twitter|x)\.com/\S*?status(?:es)?/(\d+)", re.I
)
SIZE_IN_PATH = re.compile(r"/(\d+)x(\d+)/")


def status_id(url_or_id):
    if url_or_id.isdigit():
        return url_or_id
    m = STATUS.search(url_or_id)
    return m.group(1) if m else None


def get(url, headers=None, data=None):
    req = urllib.request.Request(
        url, data=data, headers={"User-Agent": BROWSER_UA, "Accept": "application/json", **(headers or {})}
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status, r.read().decode("utf-8", "replace")
    except Exception as exc:  # noqa: BLE001 -- a probe reports failures, it does not raise
        return getattr(exc, "code", "ERR"), str(exc)


def tier1(sid):
    """Kotlin: XGuest. What x.com does for a visitor who is not signed in."""
    auth = {"Authorization": "Bearer " + BEARER}
    code, body = get("https://api.x.com/1.1/guest/activate.json", auth, data=b"")
    print("  tier 1  guest token      HTTP %s" % code)
    if code != 200:
        return None
    auth["x-guest-token"] = json.loads(body)["guest_token"]
    variables = {"tweetId": sid, "withCommunity": False, "includePromotedContent": False, "withVoice": False}
    features = {**{k: True for k in ON}, **{k: False for k in OFF}}
    code, body = get(
        QUERY + "?" + urllib.parse.urlencode(
            {"variables": json.dumps(variables), "features": json.dumps(features)}),
        auth,
    )
    print("          post             HTTP %s" % code)
    if code != 200:
        return None
    result = ((json.loads(body).get("data") or {}).get("tweetResult") or {}).get("result")
    if not result:
        print("          deleted, or not public")
        return None
    if result.get("__typename") == "TweetUnavailable":
        print("          unavailable signed out: %s" % result.get("reason"))
        return None
    if result.get("__typename") == "TweetTombstone":
        print("          only shown to people signed in")
        return None
    post = result.get("tweet") or result
    legacy = post.get("legacy") or {}
    out = []
    for media in (legacy.get("extended_entities") or {}).get("media") or []:
        # mp4 only -- HLS needs a player, not a downloader.
        for v in (media.get("video_info") or {}).get("variants") or []:
            if v.get("content_type") == "video/mp4" and v.get("url"):
                out.append((v["url"], v.get("bitrate") or 0))
    if not out:
        print("          no video in this post")
        return None
    user = ((post.get("core") or {}).get("user_results") or {}).get("result") or {}
    who = (user.get("legacy") or {}).get("screen_name") or (user.get("core") or {}).get("screen_name")
    return {"who": who, "variants": out, "via": "the guest API"}


def tier2(sid):
    """Public FixTweet mirror. Only the LOOKUP crosses it; the bytes still come from X's CDN."""
    code, body = get("https://api.fxtwitter.com/status/%s" % sid)
    print("  tier 2  mirror           HTTP %s" % code)
    if code != 200:
        return None
    try:
        tweet = json.loads(body).get("tweet") or {}
    except ValueError:
        return None
    videos = (tweet.get("media") or {}).get("videos") or []
    if not videos:
        print("          mirror found no video")
        return None
    video = videos[0]
    out = []
    for v in video.get("variants") or []:
        link = v.get("url") or ""
        kind = v.get("content_type") or v.get("type") or ""
        if link and ("mp4" in kind or ".mp4" in link):
            m = SIZE_IN_PATH.search(link)
            out.append((link, v.get("bitrate") or (int(m.group(1)) * int(m.group(2)) if m else 0)))
    if not out and video.get("url"):
        out.append((video["url"], 0))
    if not out:
        return None
    return {
        "who": (tweet.get("author") or {}).get("screen_name"),
        "variants": out,
        "via": "mirror",
    }


def tier3(sid):
    """Kotlin: XMirror. The second mirror, for what FixTweet does not have. One rendition only."""
    code, body = get("https://api.vxtwitter.com/i/status/%s" % sid,
                     {"User-Agent": "Trawl (+https://github.com/uukjtisa/trawl)"})
    print("  tier 3  second mirror    HTTP %s" % code)
    try:
        post = json.loads(body)
    except ValueError:
        return None
    out = [(m["url"], m["size"]["width"] * m["size"]["height"])
           for m in post.get("media_extended") or [] if m.get("type") != "image"]
    return {"who": post.get("user_screen_name"), "variants": out, "via": "the second mirror"} if out else None


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    sid = status_id(sys.argv[1])
    if not sid:
        print("not an x.com/twitter.com status link")
        return 1

    print("status %s" % sid)
    result = tier1(sid) or tier2(sid) or tier3(sid)
    if not result:
        print("\nUNRESOLVED -- the app would hand this to yt-dlp.")
        return 1

    print("\nRESOLVED via %s  (@%s)" % (result["via"], result["who"]))
    for link, bitrate in sorted(result["variants"], key=lambda x: x[1]):
        m = SIZE_IN_PATH.search(link)
        size = "%sx%s" % (m.group(1), m.group(2)) if m else "?"
        print("   %-11s %9s bps  %s" % (size, bitrate, link[:78]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
