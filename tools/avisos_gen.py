"""
Genera app/src/main/java/uy/eco/musica/EspecialData.kt con los avisos programados, cifrados para
cada destinatario (la clave sale de su identidad en la app: sin ella no se pueden leer).
Entrada: el JSON descifrado de config/especial.json.enc (lo pasa la compilación).
"""
import base64, hashlib, json, os, sys
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

src, out = sys.argv[1], sys.argv[2]
d = json.load(open(src, encoding="utf-8"))
payload = {k: d[k] for k in ("fecha", "l1", "l2", "avisos")}
blobs = {}
for who, target in [(w, True) for w in d.get("destinos", [])] + [(w, False) for w in d.get("vista_previa", [])]:
    fp = hashlib.sha256(("alfa-aviso-id:" + who).encode()).hexdigest()[:24]
    key = hashlib.sha256(("alfa-aviso-clave:" + who).encode()).digest()
    iv = os.urandom(12)
    body = json.dumps(dict(payload, objetivo=target), ensure_ascii=False).encode()
    blobs[fp] = base64.b64encode(iv + AESGCM(key).encrypt(iv, body, None)).decode()
lines = ",\n".join(f'        "{k}" to "{v}"' for k, v in blobs.items())
open(out, "w", encoding="utf-8").write(f"""package uy.eco.musica

// Generado por tools/avisos_gen.py durante la compilación (no editar).
internal object EspecialData {{
    val BLOBS: Map<String, String> = mapOf(
{lines},
    )
}}
""")
print(f"Avisos: {len(blobs)} destinatarios")
