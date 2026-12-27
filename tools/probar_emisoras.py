"""Prueba que cada emisora precargada (app/src/main/assets/emisoras.json) esté transmitiendo.
No frena la compilación: deja un aviso por cada emisora que no responde."""
import json, sys, urllib.request, concurrent.futures as cf

UA = {"User-Agent": "ExoPlayerLib/2.19.1", "Icy-MetaData": "0"}
st = json.load(open(sys.argv[1] if len(sys.argv) > 1 else "contenido/radios.json", encoding="utf-8"))

def probe_hls(url, depth=0):
    from urllib.parse import urljoin
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=15) as r:
        text = r.read(200000).decode("utf-8", "ignore"); final = r.geturl()
    lines = [l.strip() for l in text.splitlines() if l.strip() and not l.startswith("#")]
    if not lines:
        return False, "lista HLS vacía"
    nxt = urljoin(final, lines[0])
    if ".m3u8" in nxt and depth < 2:
        return probe_hls(nxt, depth + 1)
    with urllib.request.urlopen(urllib.request.Request(nxt, headers=UA), timeout=15) as r:
        return len(r.read(65536)) > 4000, "HLS"

def probe(s):
    if ".m3u8" in s["url"]:
        try:
            ok, info = probe_hls(s["url"])
            return s, ok, info
        except Exception as e:
            return s, False, str(e)[:80]
    try:
        with urllib.request.urlopen(urllib.request.Request(s["url"], headers=UA), timeout=15) as r:
            data, ct = r.read(32768), r.headers.get("Content-Type", "")
            return s, len(data) > 4000 and "html" not in ct, ct
    except Exception as e:
        return s, False, str(e)[:80]

with cf.ThreadPoolExecutor(16) as ex:
    res = list(ex.map(probe, st))
bad = [(s, info) for s, ok, info in res if not ok]
for s, info in bad:
    print(f"::warning::Emisora sin respuesta: {s['nombre']} ({s['banda']} {s['frecuencia']}) — {info}")
print(f"::notice::Emisoras: {len(st) - len(bad)} de {len(st)} transmitiendo")
