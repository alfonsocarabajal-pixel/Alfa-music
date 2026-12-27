"""Sube a Firebase el contenido que la app lee sin actualizarse (saludos, radios, fondos del widget, paisajes de la tele). Usa la clave de servicio."""
import json, os, sys, urllib.request
sys.path.insert(0, os.path.dirname(__file__))
import fs_auth

P, G = os.environ["FS_PROJECT"], os.environ["FS_GROUP"]
BASE = f"https://firestore.googleapis.com/v1/projects/{P}/databases/(default)/documents/grupos/{G}/contenido"
for name in ("saludos", "radios", "fondos", "paisajes"):
    if not os.path.exists(f"contenido/{name}.json"):
        continue
    data = json.load(open(f"contenido/{name}.json", encoding="utf-8"))  # también valida que el JSON esté bien
    body = json.dumps({"fields": {"json": {"stringValue": json.dumps(data, ensure_ascii=False)}}}).encode()
    req = urllib.request.Request(f"{BASE}/{name}", data=body, method="PATCH",
                                 headers={"Content-Type": "application/json", **fs_auth.headers()})
    urllib.request.urlopen(req, timeout=30).read()
    print(f"::notice::Contenido «{name}» publicado ({len(data)} elementos)")
