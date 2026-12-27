"""Lee el registro de errores (grupos/G/errores) y lo guarda como JSON en errores.json."""
import json, os, sys, urllib.request
sys.path.insert(0, os.path.dirname(__file__))
import fs_auth
API = "https://firestore.googleapis.com/v1/"
P, G = os.environ["FS_PROJECT"], os.environ["FS_GROUP"]
base = f"{API}projects/{P}/databases/(default)/documents/grupos/{G}/errores?pageSize=300"
docs, token = [], ""
while True:
    req = urllib.request.Request(base + (f"&pageToken={token}" if token else ""), headers=fs_auth.headers())
    with urllib.request.urlopen(req, timeout=30) as r:
        page = json.loads(r.read())
    docs += page.get("documents", [])
    token = page.get("nextPageToken")
    if not token:
        break
out = []
for d in docs:
    f = d.get("fields", {})
    v = lambda k: next(iter((f.get(k) or {"x": ""}).values()))
    out.append({"id": d["name"].rsplit("/", 1)[-1], "quien": v("quien"), "modelo": v("modelo"), "version": v("version"),
                "fecha": v("fecha"), "tipo": v("tipo"), "detalle": v("detalle"), "creado": d.get("createTime", "")})
json.dump(out, open("errores.json", "w"), ensure_ascii=False, indent=1)
print(f"::notice::{len(out)} errores leídos")
