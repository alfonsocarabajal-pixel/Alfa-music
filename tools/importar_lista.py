"""
Importa una lista de temas (listas/*.txt, formato "Canción — Artista") como playlist
en TODOS los grupos de Alfa Music (Firebase Firestore, API REST).
Busca cada tema en YouTube con yt-dlp (solo búsqueda, sin descargar nada).
Uso (en GitHub Actions): python tools/importar_lista.py listas/bajada.txt
Variables de entorno: FS_PROJECT, FS_GROUP, FS_ADMIN.
"""
import fs_auth
import json, os, re, sys, time, unicodedata, urllib.parse, urllib.request, urllib.error
import yt_dlp

API = "https://firestore.googleapis.com/v1/"
P, G, ADMIN = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ["FS_ADMIN"]
ROOT = f"projects/{P}/databases/(default)/documents"
GROUP_PATH = f"{ROOT}/grupos/{G}"


def http(method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json", **fs_auth.headers()})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"{}")


def norm(s):
    s = unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode().lower()
    s = re.sub(r"\s+-\s+.*$", "", s)           # " - Remasterizado 2008", " - En Vivo", ...
    s = re.sub(r"\(.*?\)", "", s)               # "(feat. ...)"
    return re.sub(r"[^a-z0-9]+", " ", s).strip()


def clean_title(t):
    t = re.sub(r"\s+-\s+(Remaster\w*|Remasterizado|En Vivo|Edit|Radio Version|Single Mix|Spanish Version|"
               r"Spanglish|English Version|Original.*|Nueva Versi.n.*|Las Ventas.*).*$", "", t, flags=re.I)
    return t.strip()


def read_list(path):
    global PERSONAL
    name, items, seen = "Playlist", [], set()
    for line in open(path, encoding="utf-8"):
        line = line.strip()
        if not line:
            continue
        # Comentarios: "# ..." (con espacio). Un tema puede empezar con "#", p. ej. "#Canta".
        if line == "#" or line.startswith("# "):
            m = re.match(r"#\s*nombre:\s*(.+)", line)
            if m:
                name = m.group(1).strip()
            # «# personal: archivo.enc»: playlist del administrador compartida con las personas
            # que dice ese archivo (cifrado, porque el repositorio es público).
            m = re.match(r"#\s*personal:\s*(.+)", line)
            if m:
                PERSONAL = m.group(1).strip()
            continue
        title, _, artists = line.partition(" — ")
        first_artist = artists.split(",")[0].strip()
        key = norm(title) + "|" + norm(first_artist)
        if key in seen:
            continue
        seen.add(key)
        items.append((clean_title(title), artists.strip(), first_artist))
    return name, items


def similar(a, b):
    """¿El título encontrado se parece al buscado? (comparte la mayoría de las palabras)."""
    wa, wb = set(norm(a).split()), set(norm(b).split())
    return bool(wa) and len(wa & wb) >= max(1, (len(wa) + 1) // 2)


def search_music(ydl, title, artist):
    """YouTube Music, sección Canciones: trae el audio oficial (no videoclips ni subidas de fans)."""
    q = urllib.parse.quote(f"{title} {artist}")
    try:
        res = ydl.extract_info(f"https://music.youtube.com/search?q={q}#songs", download=False)
    except Exception as e:  # noqa
        print(f"  error buscando en YouTube Music '{title}': {e}")
        time.sleep(2)
        return None, 0
    for e in (res.get("entries") or [])[:5]:
        vid = e.get("id") or ""
        if len(vid) != 11 or not similar(title, e.get("title") or ""):
            continue
        d = int(e.get("duration") or 0)
        if d and not 60 <= d <= 900:
            continue
        return vid, d
    return None, 0


def search(ydl, title, artist):
    vid, d = search_music(ydl, title, artist)
    if vid:
        STATS["music"] += 1
        return vid, d
    for q in (f"{artist} - {title}", f"{title} {artist}"):
        try:
            res = ydl.extract_info(f"ytsearch5:{q}", download=False)
        except Exception as e:  # noqa
            print(f"  error buscando '{q}': {e}")
            time.sleep(2)
            continue
        for e in res.get("entries") or []:
            d = e.get("duration") or 0
            if e.get("id") and len(e["id"]) == 11 and 60 <= d <= 900:
                STATS["youtube"] += 1
                return e["id"], int(d)
    return None, 0


STATS = {"music": 0, "youtube": 0}
PERSONAL = None


def personal_target(enc_path):
    """Dueño (el administrador) y con quiénes se comparte, buscando a cada persona por su nombre."""
    import hashlib, subprocess
    raw = subprocess.run(["openssl", "enc", "-d", "-aes-256-cbc", "-pbkdf2", "-in", enc_path, "-pass", "env:ALFA_KS_PASS"],
                         check=True, capture_output=True).stdout
    names = json.loads(raw)["compartir"]
    owner = "adm-" + hashlib.sha256(f"alfa:{ADMIN}".encode()).hexdigest()[:16]
    res = http("GET", f"{API}{GROUP_PATH}/usuarios?pageSize=300")
    by_name = {}
    for d in res.get("documents", []):
        f = d.get("fields", {})
        if f.get("activo", {}).get("booleanValue", True):
            by_name.setdefault(norm(f.get("nombre", {}).get("stringValue", "")), d["name"].rsplit("/", 1)[-1])
    members, missing = [owner], []
    for n in names:
        uid = by_name.get(norm(n))
        if uid and uid not in members:
            members.append(uid)
        elif not uid:
            missing.append(n)
    if missing:
        print(f"::warning::{len(missing)} persona(s) no encontradas para compartir")
    return owner, members


def all_groups():
    """Todos los grupos: el principal + los creados por el administrador."""
    groups = {"principal"}
    res = http("GET", f"{API}{GROUP_PATH}/admins/{ADMIN}/grupos?pageSize=300")
    for d in res.get("documents", []):
        groups.add(d["name"].rsplit("/", 1)[-1])
    return groups


def collection(g):
    return f"{GROUP_PATH}/equipos/{g}/playlists"  # el principal también (mudanza de dic/2026)


def exists(url):
    try:
        http("GET", url)
        return True
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return False
        raise


def main():
    # --solo-faltantes: agrega la lista únicamente en los grupos que todavía no la tienen
    # (no toca las copias que ya existen, aunque las hayan editado).
    only_missing = "--solo-faltantes" in sys.argv
    path = [a for a in sys.argv[1:] if not a.startswith("--")][0]
    name, items = read_list(path)
    doc_id = re.sub(r"[^a-z0-9]+", "-", norm(name)).strip("-") or "lista"
    # Desde la mudanza (dic/2026) las listas importadas son «De Alfa Music»: una sola copia que ven todos.
    if only_missing:
        print("Ya no hay grupos: no hace falta sincronizar")
        return
    print(f"Lista '{name}': {len(items)} temas sin repetir")

    songs, missing = [], []
    # playlistend: solo los primeros 5 resultados de cada búsqueda (si no, recorre muchas páginas y es lento).
    with yt_dlp.YoutubeDL({"quiet": True, "extract_flat": True, "skip_download": True, "noplaylist": True,
                           "playlistend": 5}) as ydl:
        for i, (title, artists, first) in enumerate(items, 1):
            vid, dur = search(ydl, title, first)
            if not vid:
                missing.append(f"{title} — {artists}")
                print(f"[{i}] NO ENCONTRADO: {title} — {artists}")
                continue
            print(f"[{i}] {title} — {artists} -> {vid}")
            songs.append({"mapValue": {"fields": {
                "id": {"stringValue": vid},
                "t": {"stringValue": title},
                "a": {"stringValue": artists},
                "d": {"integerValue": str(dur)},
                "th": {"stringValue": f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg"},
                "art": {"stringValue": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"},
            }}})

    fields = {
        "nombre": {"stringValue": name},
        "autor": {"stringValue": "Denis"},
        "actualizada": {"integerValue": str(int(time.time() * 1000))},
        "canciones": {"arrayValue": {"values": songs}},
    }
    saved = "--prueba" not in sys.argv  # prueba: busca pero no guarda nada
    if saved and PERSONAL:
        owner, members = personal_target(PERSONAL)
        fields.update({
            "duenio": {"stringValue": owner},
            "participantes": {"arrayValue": {"values": [{"stringValue": m} for m in members]}},
            "editores": {"arrayValue": {"values": [{"stringValue": owner}]}},
        })
        http("POST", f"{API}{ROOT}:commit",
             {"writes": [{"update": {"name": f"{GROUP_PATH}/listas/{doc_id}-{owner[-6:]}", "fields": fields}}]})
        print(f"::notice::Playlist '{name}' guardada como tuya y compartida con {len(members) - 1} personas")
        saved = False  # no va a «De Alfa Music»
    elif saved:
        http("POST", f"{API}{ROOT}:commit",
             {"writes": [{"update": {"name": f"{GROUP_PATH}/oficiales/{doc_id}", "fields": fields}}]})
        print(f"Playlist '{name}' guardada en «De Alfa Music»")

    summary = (f"'{name}': {len(songs)} de {len(items)} temas encontrados "
               f"({STATS['music']} de YouTube Music, {STATS['youtube']} de YouTube)"
               + (", en «De Alfa Music»." if saved else ", como playlist tuya compartida." if PERSONAL and "--prueba" not in sys.argv else " (prueba, sin guardar)."))
    if missing:
        summary += " No encontrados: " + " | ".join(missing)
    print("::notice::" + summary)


if __name__ == "__main__":
    main()
