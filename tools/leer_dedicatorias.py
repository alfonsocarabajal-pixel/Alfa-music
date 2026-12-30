"""Lee las dedicatorias y las personas (para revisar a quién llegó cada una). Salida: dedicatorias.json"""
import fs_auth
import hashlib, json, os, urllib.request

API = "https://firestore.googleapis.com/v1/"
P, G, ADMIN = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ.get("FS_ADMIN", "")
ROOT = f"projects/{P}/databases/(default)/documents/grupos/{G}"


def docs(col):
    out, tok = [], None
    while True:
        url = f"{API}{ROOT}/{col}?pageSize=300" + (f"&pageToken={tok}" if tok else "")
        req = urllib.request.Request(url, headers=fs_auth.headers())
        r = json.loads(urllib.request.urlopen(req, timeout=30).read())
        out += r.get("documents", [])
        tok = r.get("nextPageToken")
        if not tok:
            return out


def val(v):
    if v is None:
        return None
    for k in ("stringValue", "integerValue", "booleanValue"):
        if k in v:
            return v[k]
    if "mapValue" in v:
        return {k: val(x) for k, x in v["mapValue"].get("fields", {}).items()}
    return str(v)


out = {
    "admin": "adm-" + hashlib.sha256(("alfa:" + ADMIN).encode()).hexdigest()[:16] if ADMIN else "",
    "usuarios": [{"id": d["name"].rsplit("/", 1)[1], **{k: val(x) for k, x in d.get("fields", {}).items()}} for d in docs("usuarios")],
    "dedicatorias": [{"id": d["name"].rsplit("/", 1)[1], **{k: val(x) for k, x in d.get("fields", {}).items()}} for d in docs("dedicatorias")],
}
json.dump(out, open("dedicatorias.json", "w"), ensure_ascii=False, indent=1)
print(len(out["usuarios"]), "personas,", len(out["dedicatorias"]), "dedicatorias")
