"""Arma contenido/paisajes.json con fotos destacadas de paisajes de Wikimedia Commons (libres, con autor y licencia).
Solo apaisadas y grandes (para la tele). Se publica en Firebase con publicar_contenido.py."""
import json, random, re, html, urllib.parse, urllib.request

API = "https://commons.wikimedia.org/w/api.php"
UA = {"User-Agent": "AlfaMusic/1.0 (app de musica; https://github.com/alfonsocarabajal-pixel/Alfa-music)"}
CATS = {
    "paisajes": ["Featured pictures of landscapes", "Quality images of landscapes"],
    "montañas": ["Featured pictures of mountains"],
    "mar": ["Featured pictures of beaches", "Featured pictures of coasts", "Featured pictures of seascapes"],
    "lagos": ["Featured pictures of lakes", "Featured pictures of waterfalls", "Featured pictures of rivers"],
    "bosques": ["Featured pictures of forests"],
    "cielos": ["Featured pictures of sunsets", "Featured pictures of sunrises", "Featured pictures of clouds", "Featured night shots"],
}

def get(params):
    q = urllib.parse.urlencode({**params, "format": "json", "formatversion": "2"})
    with urllib.request.urlopen(urllib.request.Request(f"{API}?{q}", headers=UA), timeout=60) as r:
        return json.loads(r.read())

def clean(s):
    s = re.sub(r"<[^>]+>", " ", s or "")
    return re.sub(r"\s+", " ", html.unescape(s)).strip()[:80]

out, seen = [], set()
for tema, cats in CATS.items():
    for cat in cats:
        cont, n = {}, 0
        while n < 400:
            try:
                d = get({"action": "query", "generator": "categorymembers", "gcmtitle": "Category:" + cat,
                         "gcmtype": "file", "gcmlimit": "100", "prop": "imageinfo",
                         "iiprop": "url|size|extmetadata", "iiurlwidth": "1920",
                         "iiextmetadatafilter": "Artist|LicenseShortName", **cont})
            except Exception as e:
                print("fallo", cat, e); break
            for p in d.get("query", {}).get("pages", []):
                ii = (p.get("imageinfo") or [{}])[0]
                w, h, url = ii.get("width", 0), ii.get("height", 0), ii.get("thumburl")
                if not url or w < 1920 or w < h * 1.3 or p["title"] in seen:
                    continue
                if not url.lower().split("?")[0].endswith((".jpg", ".jpeg")):
                    continue
                m = ii.get("extmetadata", {})
                seen.add(p["title"])
                out.append({"u": url, "autor": clean(m.get("Artist", {}).get("value")) or "Wikimedia Commons",
                            "licencia": clean(m.get("LicenseShortName", {}).get("value")), "tema": tema})
                n += 1
            if "continue" not in d:
                break
            cont = d["continue"]
        print(f"{cat}: {n}")

random.seed(7)
random.shuffle(out)
# Como mucho 120 por tema, para que haya variedad.
per, final = {}, []
for f in out:
    if per.get(f["tema"], 0) < 120:
        per[f["tema"]] = per.get(f["tema"], 0) + 1
        final.append(f)
json.dump(final, open("contenido/paisajes.json", "w", encoding="utf-8"), ensure_ascii=False, indent=0)
print(f"::notice::Paisajes: {len(final)} fotos ({', '.join(f'{k} {v}' for k, v in per.items())})")
