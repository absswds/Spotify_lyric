"""Add the English-locale title/artists (what the phone's Spotify reports) to a playlist export.

Usage: python enrich.py <export.json> <out.json>
Fetches the public embed page for each track with Accept-Language: en-US.
"""
import json, re, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor

src, out = sys.argv[1], sys.argv[2]
d = json.load(open(src, encoding="utf-8"))
NEXT = re.compile(r'<script id="__NEXT_DATA__" type="application/json">(.*?)</script>', re.S)


def fetch(track):
    tid = track["uri"].split(":")[-1]
    req = urllib.request.Request(
        f"https://open.spotify.com/embed/track/{tid}",
        headers={"Accept-Language": "en-US", "User-Agent": "Mozilla/5.0"},
    )
    for attempt in range(3):
        try:
            html = urllib.request.urlopen(req, timeout=15).read().decode("utf-8")
            m = NEXT.search(html)
            ent = json.loads(m.group(1))["props"]["pageProps"]["state"]["data"]["entity"]
            return {
                "id": tid,
                "title": track["name"],
                "artists": [a["name"] for a in track["artists"]],
                "album": track["album"]["name"],
                "durationMs": track["duration"]["totalMilliseconds"],
                "titleEn": ent.get("title") or ent.get("name") or track["name"],
                "artistsEn": [a["name"] for a in ent.get("artists", [])] or [a["name"] for a in track["artists"]],
            }
        except Exception as e:  # noqa: BLE001
            err = e
            time.sleep(1 + attempt)
    print("failed", tid, track["name"], err, file=sys.stderr)
    return {
        "id": tid, "title": track["name"], "artists": [a["name"] for a in track["artists"]],
        "album": track["album"]["name"], "durationMs": track["duration"]["totalMilliseconds"],
        "titleEn": track["name"], "artistsEn": [a["name"] for a in track["artists"]],
    }


with ThreadPoolExecutor(4) as ex:
    rows = list(ex.map(fetch, d["tracks"]))
json.dump({"tracks": rows}, open(out, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
diff = [r for r in rows if r["artistsEn"] != r["artists"] or r["titleEn"] != r["title"]]
print(len(rows), "tracks;", len(diff), "differ in English locale")
for r in diff[:25]:
    print(" ", r["title"], "/", r["artists"][0], "->", r["titleEn"], "/", r["artistsEn"][0])
