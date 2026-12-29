"""
Carga un artista con sus discos en la pestaña Artistas de una persona (Firebase, API REST).
Mismos datos que guarda la app: grupos/G/artistas/{usuario}_{artista}.
Uso (en GitHub Actions): python tools/cargar_artista.py "The Offspring"
Por defecto, para el administrador; con USUARIO=... para otra persona.
Se cargan álbumes, en vivo y recopilatorios (no sencillos ni EP), igual que la app por defecto.
"""
import fs_auth
import hashlib, json, os, re, sys, time, urllib.request
from ytmusicapi import YTMusic

API = "https://firestore.googleapis.com/v1/"
P, G, ADMIN = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ["FS_ADMIN"]
ROOT = f"projects/{P}/databases/(default)/documents/grupos/{G}"

LIVE = re.compile(r"\b(live|en vivo|ao vivo|unplugged|in concert|en concierto|desde el|live at|live in)\b")
BEST = re.compile(r"(greatest hits|grandes [eé]xitos|best of|lo mejor de|the collection|colecci[oó]n|anthology|antolog[ií]a|"
                  r"essential|the very best|hits|singles|[eé]xitos|grandes canciones|gold\b|lo esencial|\bwith the\b|\bstuff\b)")


def classify(kind, title):
    k = (kind or "").lower()
    if k == "single":
        return "single"
    if k == "ep":
        return "ep"
    t = title.lower()
    if LIVE.search(t):
        return "vivo"
    if BEST.search(t):
        return "recopilatorio"
    return "album"


def biggest(thumbs):
    return max(thumbs or [{}], key=lambda t: t.get("width", 0)).get("url", "")


def main():
    name = sys.argv[1]
    user = os.environ.get("USUARIO") or "adm-" + hashlib.sha256(("alfa:" + ADMIN).encode()).hexdigest()[:16]
    yt = YTMusic(language="es", location="UY")
    found = [r for r in yt.search(name, filter="artists") if r.get("browseId")]
    if not found:
        sys.exit(f"No se encontró el artista {name}")
    art = found[0]
    artist = yt.get_artist(art["browseId"])
    print("Artista:", artist.get("name"), art["browseId"])
    albums = []
    for section in ("albums", "singles"):
        sec = artist.get(section) or {}
        items = sec.get("results") or []
        if sec.get("params") and sec.get("browseId"):
            try:
                items = yt.get_artist_albums(sec["browseId"], sec["params"])
            except Exception as e:
                print("  (no se pudo ver la lista completa de", section, e, ")")
        for a in items:
            kind = (a.get("type") or ("Single" if section == "singles" else "Album"))
            albums.append({"id": a["browseId"], "t": a["title"], "tipo": classify(kind, a["title"]), "anio": str(a.get("year") or ""),
                           "art": re.sub(r"=w\d+-h\d+", "=w544-h544", biggest(a.get("thumbnails")))})
    seen, discos = set(), []
    for a in albums:
        if a["id"] in seen or a["tipo"] in ("single", "ep"):
            continue
        seen.add(a["id"])
        info = yt.get_album(a["id"])
        small = re.sub(r"=w\d+-h\d+", "=w226-h226", a["art"])
        temas = [{
            "id": t["videoId"], "t": t["title"],
            "a": ", ".join(x["name"] for x in (t.get("artists") or [])) or artist.get("name", ""),
            "d": int(t.get("duration_seconds") or 0), "th": small, "art": a["art"],
        } for t in info.get("tracks", []) if t.get("videoId")]
        if not temas:
            continue
        a["temas"] = temas
        discos.append(a)
        print(f"  {a['tipo']:<14} {a['anio']}  {a['t']}  ({len(temas)} temas)")
        time.sleep(0.3)
    doc = f"{ROOT}/artistas/{user}_{art['browseId']}"
    fields = {
        "usuario": {"stringValue": user}, "artista": {"stringValue": art["browseId"]},
        "nombre": {"stringValue": artist.get("name") or name},
        "foto": {"stringValue": biggest(art.get("thumbnails"))[:600]},
        "discos": {"stringValue": json.dumps(discos, ensure_ascii=False)},
        "actualizado": {"integerValue": str(int(time.time() * 1000))},
    }
    req = urllib.request.Request(API + doc, data=json.dumps({"fields": fields}).encode(), method="PATCH",
                                 headers={"Content-Type": "application/json", **fs_auth.headers()})
    urllib.request.urlopen(req, timeout=30).read()
    print(f"Listo: {len(discos)} discos guardados.")


if __name__ == "__main__":
    main()
