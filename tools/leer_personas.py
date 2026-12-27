"""Lee invitaciones emitidas, invitaciones vivas, cuentas y usuarios; guarda personas.json (se cifra en CI)."""
import json, os, sys, urllib.request
sys.path.insert(0, os.path.dirname(__file__))
import fs_auth
API = "https://firestore.googleapis.com/v1/"
P, G, A = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ["FS_ADMIN"]
ROOT = f"projects/{P}/databases/(default)/documents/grupos/{G}"

def docs(path):
    out, tok = [], ""
    while True:
        req = urllib.request.Request(f"{API}{ROOT}/{path}?pageSize=300" + (f"&pageToken={tok}" if tok else ""), headers=fs_auth.headers())
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                page = json.loads(r.read())
        except urllib.error.HTTPError as e:
            return {"error": e.code}
        for d in page.get("documents", []):
            out.append({"id": d["name"].rsplit("/", 1)[-1],
                        **{k: next(iter(v.values())) for k, v in d.get("fields", {}).items()}})
        tok = page.get("nextPageToken")
        if not tok:
            return out

data = {k: docs(p) for k, p in {
    "emitidas": f"admins/{A}/emitidas", "invitaciones": "invitaciones",
    "cuentas": "cuentas", "usuarios": "usuarios"}.items()}
json.dump(data, open("personas.json", "w"), ensure_ascii=False, indent=1)
print("::notice::" + ", ".join(f"{k}: {len(v) if isinstance(v, list) else v}" for k, v in data.items()))
