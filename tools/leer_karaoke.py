"""Lee la sincronización guardada de cada karaoke (grupos/G/karaoke) y la guarda en karaoke.json."""
import json, os, urllib.request
API = "https://firestore.googleapis.com/v1/"
P, G = os.environ["FS_PROJECT"], os.environ["FS_GROUP"]
out, token = [], ""
while True:
    url = f"{API}projects/{P}/databases/(default)/documents/grupos/{G}/karaoke?pageSize=300" + (f"&pageToken={token}" if token else "")
    with urllib.request.urlopen(url, timeout=30) as r:
        data = json.loads(r.read())
    for d in data.get("documents", []):
        f = d.get("fields", {})
        v = lambda k: next(iter((f.get(k) or {"x": ""}).values()))
        out.append({"id": d["name"].rsplit("/", 1)[-1], **{k: v(k) for k in
                    ("titulo", "ok", "lag", "ritmo", "dur", "manual", "version", "actualizada", "detalle")}})
    token = data.get("nextPageToken", "")
    if not token:
        break
out.sort(key=lambda x: -int(x["actualizada"] or 0))
json.dump(out, open("karaoke.json", "w"), ensure_ascii=False, indent=1)
print(f"::notice::{len(out)} karaokes leídas")
