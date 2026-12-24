"""Copia de seguridad de todo Firestore del grupo (usa la clave de servicio). Escribe respaldo.json."""
import json, os, sys, urllib.request
sys.path.insert(0, os.path.dirname(__file__))
import fs_auth

P, G = os.environ["FS_PROJECT"], os.environ["FS_GROUP"]
DOCS = f"projects/{P}/databases/(default)/documents"
URL = f"https://firestore.googleapis.com/v1/{DOCS}/grupos/{G}:runQuery"
COLS = ["listas", "usuarios", "cuentas", "oficiales", "contenido", "invitaciones", "emitidas", "grupos",
        "playlists", "errores"]
out = {}
for c in COLS:
    q = {"structuredQuery": {"from": [{"collectionId": c, "allDescendants": True}]}}
    req = urllib.request.Request(URL, data=json.dumps(q).encode(), method="POST",
                                 headers={"Content-Type": "application/json", **fs_auth.headers()})
    rows = json.loads(urllib.request.urlopen(req, timeout=60).read())
    out[c] = [r["document"] for r in rows if "document" in r]
json.dump(out, open("respaldo.json", "w"), ensure_ascii=False)
print("::notice::Respaldo: " + ", ".join(f"{k} {len(v)}" for k, v in out.items()))
