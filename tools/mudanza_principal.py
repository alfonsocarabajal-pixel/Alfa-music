"""
Mudanza de las playlists del grupo principal a su propia carpeta (igual que los demás grupos):
  vieja: grupos/G/playlists          (la que usan las versiones viejas, incluso sin código)
  nueva: grupos/G/equipos/principal/playlists
Modos:
  --copiar  copia de la vieja a la nueva; si ya existe en la nueva, gana la que se modificó más tarde.
            No borra nada.
  --aviso   (solo cuando el usuario lo confirme) vacía la vieja y deja una sola playlist de aviso.
"""
import json, os, sys, urllib.request, urllib.error

API = "https://firestore.googleapis.com/v1/"
P, G = os.environ["FS_PROJECT"], os.environ["FS_GROUP"]
ROOT = f"projects/{P}/databases/(default)/documents"
OLD = f"{ROOT}/grupos/{G}/playlists"
NEW = f"{ROOT}/grupos/{G}/equipos/principal/playlists"
AVISO = "⚠️ TU APP ESTÁ VIEJA · Pedile el link a Denis"


def http(method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"{}")


def list_docs(coll):
    out, token = {}, None
    while True:
        url = API + coll + "?pageSize=300" + (f"&pageToken={token}" if token else "")
        try:
            res = http("GET", url)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return out
            raise
        for d in res.get("documents", []):
            out[d["name"].rsplit("/", 1)[-1]] = d
        token = res.get("nextPageToken")
        if not token:
            return out


def name_of(d):
    return d.get("fields", {}).get("nombre", {}).get("stringValue") or d["name"].rsplit("/", 1)[-1]


def copiar():
    old, new = list_docs(OLD), list_docs(NEW)
    print(f"vieja: {len(old)} playlists · nueva: {len(new)} playlists")
    copied = 0
    for pid, d in old.items():
        if name_of(d) == AVISO:
            continue
        if pid in new and new[pid]["updateTime"] >= d["updateTime"]:
            continue  # la nueva ya está igual o más actualizada
        http("PATCH", f"{API}{NEW}/{pid}", {"fields": d.get("fields", {})})
        copied += 1
        print(f"  copiada: {name_of(d)}")
    total = len(list_docs(NEW))
    msg = f"Mudanza: {copied} playlists copiadas/actualizadas; la nueva ubicación tiene {total}"
    print(f"::notice::{msg}")
    if total < len([d for d in old.values() if name_of(d) != AVISO]):
        print("::error::La nueva ubicación tiene menos playlists que la vieja"); sys.exit(1)


def aviso():
    old = list_docs(OLD)
    for pid, d in old.items():
        if name_of(d) != AVISO:
            http("DELETE", f"{API}{OLD}/{pid}")
    import time
    now = str(int(time.time() * 1000))
    http("PATCH", f"{API}{OLD}/zz-aviso-app-vieja", {"fields": {
        "nombre": {"stringValue": AVISO},
        "autor": {"stringValue": "Denis"},
        "actualizada": {"integerValue": now},
        "canciones": {"arrayValue": {}},
    }})
    print(f"::notice::Ubicación vieja vaciada: queda solo «{AVISO}»")


if "--copiar" in sys.argv:
    copiar()
elif "--aviso" in sys.argv:
    aviso()
