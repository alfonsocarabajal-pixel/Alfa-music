"""
Reglas de Firestore con la clave de servicio (secreto FIREBASE_SA):
  leer      -> guarda las reglas publicadas en reglas-actuales.rules
  publicar  -> publica firestore.rules (completando {{GRUPO}} y {{ADMIN}} desde la configuración)
"""
import json, os, sys
from google.oauth2 import service_account
from google.auth.transport.requests import AuthorizedSession

sa = json.loads(os.environ["FIREBASE_SA"])
P = os.environ.get("FS_PROJECT") or sa["project_id"]
creds = service_account.Credentials.from_service_account_info(
    sa, scopes=["https://www.googleapis.com/auth/firebase", "https://www.googleapis.com/auth/cloud-platform"])
s = AuthorizedSession(creds)
API = f"https://firebaserules.googleapis.com/v1/projects/{P}"

def check(r):
    if r.status_code >= 400:
        print(f"::error::Firebase respondió {r.status_code}: {r.text[:300]}"); sys.exit(1)
    return r.json()

mode = sys.argv[1]
if mode == "leer":
    rel = check(s.get(f"{API}/releases/cloud.firestore"))
    rs = check(s.get(f"https://firebaserules.googleapis.com/v1/{rel['rulesetName']}"))
    open("reglas-actuales.rules", "w").write(rs["source"]["files"][0]["content"])
    print("::notice::Clave de servicio OK: reglas leídas (" + str(len(rs["source"]["files"][0]["content"])) + " caracteres)")
elif mode == "publicar":
    content = open("firestore.rules").read().replace("{{GRUPO}}", os.environ["FS_GROUP"]).replace("{{ADMIN}}", os.environ["FS_ADMIN"])
    rs = check(s.post(f"{API}/rulesets", json={"source": {"files": [{"name": "firestore.rules", "content": content}]}}))
    check(s.patch(f"{API}/releases/cloud.firestore",
                  json={"release": {"name": f"projects/{P}/releases/cloud.firestore", "rulesetName": rs["name"]}}))
    print("::notice::Reglas publicadas en Firebase")
