"""
Mudanza de grupos a playlists por persona.
  - Cada invitación vigente queda asociada a una persona (usuarios/{id}, cuentas/{código}).
  - Las playlists de cada grupo pasan a listas/{grupo}-{id}, compartidas (y editables) entre
    todos los integrantes de ese grupo.
  - BAJADA y Cumbia Cheta pasan a «De Alfa Music» (oficiales/{id}).
No borra nada de los grupos. Se puede correr varias veces: lo ya mudado no se duplica, y si la
playlist del grupo cambió después de la mudanza (alguien con una versión vieja), se actualizan
sus canciones sin tocar con quién está compartida.
Uso: python tools/mudanza_listas.py [--prueba]   (con --prueba no escribe nada)
Variables de entorno: FS_PROJECT, FS_GROUP, FS_ADMIN.
"""
import fs_auth
import hashlib, json, os, re, secrets, string, sys, unicodedata, urllib.error, urllib.request

API = "https://firestore.googleapis.com/v1/"
P, G, ADMIN = os.environ["FS_PROJECT"], os.environ["FS_GROUP"], os.environ["FS_ADMIN"]
ROOT = f"projects/{P}/databases/(default)/documents"
GP = f"{ROOT}/grupos/{G}"
OFFICIAL = {"bajada", "cumbia-cheta"}
DRY = "--prueba" in sys.argv
writes = []


def http(method, url, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method, headers={"Content-Type": "application/json", **fs_auth.headers()})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read() or b"{}")


def get(path):
    try:
        return http("GET", API + path)
    except urllib.error.HTTPError as e:
        if e.code == 404 or (DRY and e.code == 403):  # en la prueba, antes de pegar las reglas nuevas
            return None
        raise


def docs(path):
    out, token = [], None
    while True:
        try:
            res = http("GET", API + path + "?pageSize=300" + (f"&pageToken={token}" if token else ""))
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return out
            raise
        out += res.get("documents", [])
        token = res.get("nextPageToken")
        if not token:
            return out


def s(f, k):
    v = (f or {}).get(k) or {}
    return v.get("stringValue", v.get("integerValue", ""))


def norm(t):
    t = unicodedata.normalize("NFD", (t or "").lower())
    return " ".join("".join(c for c in t if unicodedata.category(c) != "Mn").split())


def sval(v): return {"stringValue": v}
def arr(vs): return {"arrayValue": {"values": [sval(v) for v in vs]}}


def write(path, fields, mask=None):
    w = {"update": {"name": path, "fields": fields}}
    if mask:
        w["updateMask"] = {"fieldPaths": mask}
    writes.append(w)


def flush():
    global writes
    if DRY:
        writes = []
        return
    for i in range(0, len(writes), 400):
        http("POST", f"{API}{ROOT}:commit", {"writes": writes[i:i + 400]})
    writes = []


def new_id(n=16):
    a = string.ascii_letters + string.digits
    return "".join(secrets.choice(a) for _ in range(n))


admin_user = "adm-" + hashlib.sha256(("alfa:" + ADMIN).encode()).hexdigest()[:16]

# 1. Personas: una por invitación vigente (la misma persona con dos invitaciones en el mismo grupo, una sola).
issued = docs(f"{GP}/admins/{ADMIN}/emitidas")
groups = {"principal"} | {d["name"].rsplit("/", 1)[-1] for d in docs(f"{GP}/admins/{ADMIN}/grupos")}
members = {g: set() for g in groups}
members["principal"].add(admin_user)
person_of, by_name, people_new = {}, {}, 0
write(f"{GP}/usuarios/{admin_user}", {"nombre": sval("Denis"), "activo": {"booleanValue": True}})
for d in issued:
    code, f = d["name"].rsplit("/", 1)[-1], d.get("fields", {})
    if s(f, "revocada") not in ("", "0"):
        continue
    live = get(f"{GP}/invitaciones/{code}")
    lf = (live or {}).get("fields", {})
    name = s(lf, "nombre") or s(f, "nombre") or "Sin nombre"
    group = s(lf, "grupo") or s(f, "grupo") or "principal"
    acc = get(f"{GP}/cuentas/{code}")
    uid = s((acc or {}).get("fields"), "usuario")
    key = (norm(name), group)
    if not uid and norm(name) == "denis":
        uid = admin_user  # el administrador: una sola persona aunque también tenga una invitación
        write(f"{GP}/cuentas/{code}", {"usuario": sval(uid)})
    if not uid:
        uid = by_name.get(key) or new_id()
        if key not in by_name:
            people_new += 1
        write(f"{GP}/cuentas/{code}", {"usuario": sval(uid)})
    by_name.setdefault(key, uid)
    person_of[code] = uid
    write(f"{GP}/usuarios/{uid}", {"nombre": sval(name), "activo": {"booleanValue": True}})
    members.setdefault(group, set()).add(uid)
    groups.add(group)
flush()

# 2. Playlists de cada grupo -> compartidas entre sus integrantes.
created = updated = 0
for g in sorted(groups):
    for d in docs(f"{GP}/equipos/{g}/playlists"):
        pid, f = d["name"].rsplit("/", 1)[-1], d.get("fields", {})
        if pid in OFFICIAL or s(f, "nombre").startswith("⚠️"):
            continue
        target = f"{GP}/listas/" + re.sub(r"[^A-Za-z0-9_-]", "", f"{g}-{pid}")[:120]
        content = {k: f[k] for k in ("nombre", "autor", "actualizada", "canciones") if k in f}
        content["origen"] = sval(d["updateTime"])
        existing = get(target)
        if existing:
            if s(existing.get("fields"), "origen") != d["updateTime"]:
                write(target, content, mask=list(content.keys()))  # solo el contenido; no toca con quién está compartida
                updated += 1
            continue
        ms = sorted(members.get(g, set())) or [admin_user]
        author = norm(s(f, "autor"))
        owner = next((uid for (n, gg), uid in by_name.items() if gg == g and n and n == author), None)
        owner = owner or (admin_user if admin_user in ms else ms[0])
        write(target, {**content, "duenio": sval(owner), "participantes": arr(ms), "editores": arr(ms)})
        created += 1
flush()

# 3. Las de Alfa Music (desde la copia del grupo principal).
official = 0
for pid in sorted(OFFICIAL):
    d = get(f"{GP}/equipos/principal/playlists/{pid}")
    if d:
        f = d.get("fields", {})
        write(f"{GP}/oficiales/{pid}", {k: f[k] for k in ("nombre", "autor", "actualizada", "canciones") if k in f})
        official += 1
flush()

mode = "PRUEBA (no se escribió nada)" if DRY else "hecho"
print(f"::notice::Mudanza {mode}: {len(person_of)} invitaciones vigentes, {people_new} personas nuevas, "
      f"{len(groups)} grupos, {created} playlists compartidas creadas, {updated} actualizadas, {official} de Alfa Music")
