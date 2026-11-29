"""PV-07 (i) complemento: ninguna ruta acepta HTTP Basic con el usuario por omisión de Spring («user»).
Criterio fijado antes: con `Authorization: Basic user:<contraseña inventada>` cada operación no pública responde igual que
sin sesión (401/403/404 o Problem propio), nunca 2xx/3xx, y ninguna respuesta anuncia `WWW-Authenticate: Basic`.
La contraseña generada real no se lee ni se usa (está en los registros de arranque; nunca se copia).
Uso: python -X utf8 tools/measure/pv07/pv07_basic.py OUT.json"""
import base64, collections, json, sys, uuid, urllib.request, urllib.error
from pathlib import Path
sys.path.insert(0, str(Path(__file__).parent))
from pv07_matrix import load_ops, fill, OPENER  # noqa: E402

BASE = "https://d1g2zzruwt6jg.cloudfront.net"
ops = [o for o in load_ops(Path(__file__).parents[3] / "contracts/openapi/spazia-api.openapi.yaml") if "public" not in o["roles"]]
rows = []
for o in ops:
    path = fill(o["path"], {})
    for kind in ("sin_auth", "basic_user"):
        h = {"Accept": "application/json", "Origin": BASE, "User-Agent": "spazia-measure/pv07-basic"}
        if kind == "basic_user":
            h["Authorization"] = "Basic " + base64.b64encode(f"user:{uuid.uuid4().hex}".encode()).decode()
        data = b"{}" if o["method"] in ("post", "put", "patch", "delete") else None
        if data: h["Content-Type"] = "application/json"
        req = urllib.request.Request(BASE + path, data=data, method=o["method"].upper(), headers=h)
        try:
            with OPENER.open(req, timeout=20) as r: st, hd = r.status, r.headers
        except urllib.error.HTTPError as e: st, hd = e.code, e.headers
        except Exception as e: st, hd = None, {}
        rows.append({"op": f"{o['method'].upper()} {o['path']}", "kind": kind, "status": st,
                     "www_auth": (hd.get("WWW-Authenticate") or "") if hd else "", "ctype": ((hd.get("Content-Type") or "") if hd else "").split(";")[0]})
by = collections.defaultdict(dict)
for r in rows: by[r["op"]][r["kind"]] = r["status"]
diff = [k for k, v in by.items() if v.get("sin_auth") != v.get("basic_user")]
leak = [r for r in rows if r["status"] is not None and r["status"] < 400]
basic = [r for r in rows if "basic" in r["www_auth"].lower()]
ok = not leak and not basic and not diff and all(r["status"] for r in rows)
res = {"n_ops": len(ops), "n": len(rows), "dist": dict(collections.Counter(f"{r['kind']}:{r['status']}" for r in rows)),
       "ctype": dict(collections.Counter(r["ctype"] for r in rows if r["kind"] == "basic_user")),
       "leaked": leak, "www_authenticate_basic": basic, "differs_from_no_auth": diff, "cumple": ok}
json.dump(res | {"rows": rows}, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
print(json.dumps({k: v for k, v in res.items()}, ensure_ascii=False)[:1500])
