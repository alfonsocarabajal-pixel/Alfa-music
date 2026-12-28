"""Cambia el nombre de una persona en Firebase (invitaciones emitidas, invitaciones y usuarios).
Lee {"de": "...", "a": "..."} de renombrar.json (descifrado en CI). No imprime los nombres."""
import json, os, sys, urllib.request
sys.path.insert(0, os.path.dirname(__file__))
import fs_auth
API = "https://firestore.googleapis.com/v1/"
P, G, A = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ["FS_ADMIN"]
ROOT = f"projects/{P}/databases/(default)/documents/grupos/{G}"
cfg = json.load(open(sys.argv[1]))
old, new = cfg["de"].strip().lower(), cfg["a"].strip()

def call(method, url, body=None):
    req = urllib.request.Request(url, method=method, headers={**fs_auth.headers(), "Content-Type": "application/json"},
                                 data=json.dumps(body).encode() if body else None)
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"{}")

total = 0
for coll in (f"admins/{A}/emitidas", "invitaciones", "usuarios"):
    try:
        docs = call("GET", f"{API}{ROOT}/{coll}?pageSize=300").get("documents", [])
    except urllib.error.HTTPError as e:
        print(f"{coll}: error {e.code}"); continue
    n = 0
    for d in docs:
        nombre = d.get("fields", {}).get("nombre", {}).get("stringValue", "")
        if nombre.strip().lower() == old:
            call("PATCH", f"{API}{d['name']}?updateMask.fieldPaths=nombre", {"fields": {"nombre": {"stringValue": new}}})
            n += 1
    print(f"::notice::{coll.split('/')[-1]}: {n} cambiados")
    total += n
if total == 0:
    print("::error::No se encontró a nadie con ese nombre"); sys.exit(1)
