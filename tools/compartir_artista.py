"""
Copia un artista (con sus discos) de la pestaña Artistas del administrador a TODAS las personas
del grupo. Cada una lo ve en su lista y lo puede quitar si no lo quiere (no afecta a los demás).
Uso (en GitHub Actions): python tools/compartir_artista.py "The Offspring"
No pisa a quien ya lo tiene.
"""
import fs_auth
import hashlib, json, os, sys, urllib.request, urllib.error

API = "https://firestore.googleapis.com/v1/"
P, G, ADMIN = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ["FS_ADMIN"]
ROOT = f"projects/{P}/databases/(default)/documents/grupos/{G}"


def http(method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json", **fs_auth.headers()})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"{}")


def docs(collection):
    out, token = [], None
    while True:
        url = f"{API}{ROOT}/{collection}?pageSize=300" + (f"&pageToken={token}" if token else "")
        res = http("GET", url)
        out += res.get("documents", [])
        token = res.get("nextPageToken")
        if not token:
            return out


def main():
    name = sys.argv[1].strip().lower()
    admin = "adm-" + hashlib.sha256(("alfa:" + ADMIN).encode()).hexdigest()[:16]
    mine = [d for d in docs("artistas")
            if d["fields"].get("usuario", {}).get("stringValue") == admin
            and d["fields"].get("nombre", {}).get("stringValue", "").lower() == name]
    if not mine:
        sys.exit(f"El administrador no tiene a «{sys.argv[1]}» en Artistas")
    src = mine[0]["fields"]
    artist = src["artista"]["stringValue"]
    have = {d["fields"].get("usuario", {}).get("stringValue") for d in docs("artistas")
            if d["fields"].get("artista", {}).get("stringValue") == artist}
    users = [d["name"].rsplit("/", 1)[1] for d in docs("usuarios")
             if d.get("fields", {}).get("activo", {}).get("booleanValue", True)]
    added = 0
    for u in users:
        if u in have:
            continue
        fields = dict(src)
        fields["usuario"] = {"stringValue": u}
        http("PATCH", f"{API}{ROOT}/artistas/{u}_{artist}", {"fields": fields})
        added += 1
    print(f"Personas activas: {len(users)} · ya lo tenían: {len(have)} · agregado a: {added}")


if __name__ == "__main__":
    main()
