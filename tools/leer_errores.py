"""Lee el registro de errores (grupos/G/errores) y lo guarda como JSON en errores.json."""
import json, os, urllib.request
API = "https://firestore.googleapis.com/v1/"
P, G = os.environ["FS_PROJECT"], os.environ["FS_GROUP"]
url = f"{API}projects/{P}/databases/(default)/documents/grupos/{G}/errores?pageSize=300"
with urllib.request.urlopen(url, timeout=30) as r:
    docs = json.loads(r.read()).get("documents", [])
out = []
for d in docs:
    f = d.get("fields", {})
    v = lambda k: next(iter((f.get(k) or {"x": ""}).values()))
    out.append({"id": d["name"].rsplit("/", 1)[-1], "quien": v("quien"), "modelo": v("modelo"), "version": v("version"),
                "fecha": v("fecha"), "tipo": v("tipo"), "detalle": v("detalle")})
json.dump(out, open("errores.json", "w"), ensure_ascii=False, indent=1)
print(f"::notice::{len(out)} errores leídos")
