"""PV-07 (a), (h), (i) parcial y (j) contra la CDN, generado desde los `x-roles` del contrato OpenAPI.

Modos:
- anon: cada operación no pública sin sesión y con una cookie de sesión inventada; criterio: 0 respuestas 2xx/3xx.
- roles: con sesiones de prueba SD-11 (archivos JSON con `session` y `csrf`, rutas en SPAZIA_SESSION_FILE_<ROL>;
  nunca se imprimen). Rol fuera de `x-roles` → 403 o 404 (DLT-037); dentro → solo GET, no 401/403.
- origin: petición directa a la instancia (sin CDN) y a la base; criterio: sin respuesta HTTP útil ni conexión.
- cache: dos peticiones a una ruta autenticada; criterio: `no-store` y sin acierto de caché.

Salida resumida por consola; crudo JSON en --out (sin cookies ni cuerpos).
"""

from __future__ import annotations

import argparse
import collections
import json
import os
import socket
import ssl
import sys
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path

import yaml

MUTATING = {"post", "put", "patch", "delete"}


def load_ops(spec_path: Path) -> list[dict]:
    spec = yaml.safe_load(spec_path.read_text(encoding="utf-8"))
    ops = []
    for path, item in spec["paths"].items():
        for method, op in item.items():
            if method not in {"get", "post", "put", "patch", "delete"}:
                continue
            ops.append({"method": method, "path": path, "roles": op.get("x-roles") or [], "id": op.get("operationId")})
    return ops


def fill(path: str, ids: dict[str, str]) -> str:
    out = path
    while "{" in out:
        start = out.index("{")
        end = out.index("}", start)
        name = out[start + 1 : end]
        out = out[:start] + ids.get(name, str(uuid.uuid4())) + out[end + 1 :]
    return out


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):  # noqa: ANN002, ANN003
        return None


OPENER = urllib.request.build_opener(NoRedirect)


def call(base: str, method: str, path: str, cookie: str | None = None, csrf: str | None = None,
         timeout: float = 20.0) -> dict:
    headers = {"Accept": "application/json", "Origin": base, "User-Agent": "spazia-measure/pv07"}
    data = None
    if method in MUTATING:
        headers["Content-Type"] = "application/json"
        data = b"{}"
    if cookie:
        headers["Cookie"] = f"__Host-session={cookie}" + (f"; XSRF-TOKEN={csrf}" if csrf else "")
    if csrf:
        headers["X-CSRF-Token"] = csrf
    req = urllib.request.Request(base + path, data=data, method=method.upper(), headers=headers)
    t0 = time.monotonic()
    try:
        with OPENER.open(req, timeout=timeout) as r:
            st, h = r.status, r.headers
            r.read(2048)
    except urllib.error.HTTPError as e:
        st, h = e.code, e.headers
    except Exception as e:  # noqa: BLE001
        return {"status": None, "error": type(e).__name__, "ms": round((time.monotonic() - t0) * 1000)}
    return {"status": st, "ctype": (h.get("Content-Type") or "").split(";")[0], "cache": h.get("Cache-Control"),
            "xcache": h.get("X-Cache"), "ms": round((time.monotonic() - t0) * 1000)}


def session_of(role: str) -> dict | None:
    if os.environ.get("SPAZIA_SESSIONS_SSM") == "1":  # sesiones SD-11 leídas de SSM en memoria (f2-cloud/lib.py)
        sys.path.insert(0, str(Path(__file__).parents[1] / "f2-cloud"))
        import lib  # noqa: PLC0415
        return lib.token(role)
    p = os.environ.get(f"SPAZIA_SESSION_FILE_{role.upper()}")
    if not p or not Path(p).is_file():
        return None
    return json.loads(Path(p).read_text(encoding="utf-8"))


def run_anon(base: str, ops: list[dict]) -> tuple[dict, bool]:
    rows = []
    for op in ops:
        if "public" in op["roles"]:
            continue
        path = fill(op["path"], {})
        for kind, cookie in (("sin_sesion", None), ("cookie_inventada", uuid.uuid4().hex + uuid.uuid4().hex)):
            r = call(base, op["method"], path, cookie=cookie)
            rows.append({"op": f"{op['method'].upper()} {op['path']}", "kind": kind, **r})
    leaked = [r for r in rows if r["status"] is not None and r["status"] < 400]
    dist = collections.Counter(f"{r['kind']}:{r['status']}" for r in rows)
    ok = not leaked and all(r["status"] is not None for r in rows)
    return {"n": len(rows), "dist": dict(dist), "leaked": leaked, "rows": rows}, ok


def run_roles(base: str, ops: list[dict], roles: list[str]) -> tuple[dict, bool]:
    sessions = {r: session_of(r) for r in roles}
    missing = [r for r, s in sessions.items() if not s]
    if missing:
        return {"error": f"sin sesión de prueba para {missing}"}, False
    ids: dict[str, str] = {}
    first = call(base, "get", "/api/v1/spaces", cookie=sessions["admin"]["session"])
    if first.get("status") == 200:
        req = urllib.request.Request(base + "/api/v1/spaces", headers={
            "Cookie": f"__Host-session={sessions['admin']['session']}", "Accept": "application/json"})
        with urllib.request.urlopen(req, timeout=20) as resp:
            body = json.loads(resp.read())
        items = body.get("items", body if isinstance(body, list) else [])
        if items:
            ids["space_id"] = items[0].get("space_id") or items[0].get("id")
    rows = []
    for op in ops:
        if "public" in op["roles"]:
            continue
        path = fill(op["path"], ids)
        for role, s in sessions.items():
            allowed = role in op["roles"]
            if allowed and op["method"] in MUTATING:
                continue
            r = call(base, op["method"], path, cookie=s["session"], csrf=s.get("csrf"))
            st = r["status"]
            if allowed:
                verdict = "ok" if st not in (401, 403) and st is not None else "denegado_indebido"
            else:
                verdict = "ok" if st in (403, 404) else ("acceso_indebido" if st is not None and st < 400 else "otro")
            rows.append({"op": f"{op['method'].upper()} {op['path']}", "role": role, "allowed": allowed,
                         "verdict": verdict, **r})
    bad = [r for r in rows if r["verdict"] == "acceso_indebido"]
    dist = collections.Counter(f"{r['role']}:{r['verdict']}" for r in rows)
    return {"n": len(rows), "dist": dict(dist), "bad": bad, "rows": rows, "space_id_used": bool(ids)}, not bad


def tcp(host: str, port: int, timeout: float = 5.0) -> str:
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return "abierto"
    except TimeoutError:
        return "tiempo_agotado"
    except OSError as e:
        return type(e).__name__


def run_origin(origin_ip: str, db_host: str | None) -> tuple[dict, bool]:
    res = {}
    for port in (80, 443, 8080):
        res[f"tcp:{port}"] = tcp(origin_ip, port)
    for scheme, port in (("http", 80), ("http", 8080)):
        if res[f"tcp:{port}"] == "abierto":
            r = call(f"{scheme}://{origin_ip}:{port}", "get", "/api/v1/health", timeout=8)
            res[f"http:{port}/api/v1/health"] = r.get("status")
            r = call(f"{scheme}://{origin_ip}:{port}", "get", "/api/v1/spaces", timeout=8)
            res[f"http:{port}/api/v1/spaces"] = r.get("status")
    if db_host:
        res["db:5432"] = tcp(db_host, 5432)
    useful = [k for k, v in res.items() if k.startswith("http:") and isinstance(v, int) and v < 400]
    db_open = res.get("db:5432") == "abierto"
    return res, not useful and not db_open


def run_cache(base: str) -> tuple[dict, bool]:
    a = call(base, "get", "/api/v1/me")
    b = call(base, "get", "/api/v1/me")
    hit = any("hit" in (x.get("xcache") or "").lower() for x in (a, b))
    nostore = all("no-store" in (x.get("cache") or "") for x in (a, b))
    return {"a": a, "b": b}, (not hit and nostore)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--base", default=os.environ.get("SPAZIA_BASE_URL", "https://d1g2zzruwt6jg.cloudfront.net"))
    ap.add_argument("--spec", default=str(Path(__file__).resolve().parents[3] / "contracts/openapi/spazia-api.openapi.yaml"))
    ap.add_argument("--mode", choices=["anon", "roles", "origin", "cache", "all-anon"], default="all-anon")
    ap.add_argument("--roles", default="user,operator,admin")
    ap.add_argument("--origin-ip")
    ap.add_argument("--db-host")
    ap.add_argument("--out", required=True)
    a = ap.parse_args()
    ssl.create_default_context()
    ops = load_ops(Path(a.spec))
    out: dict = {"base": a.base, "ops": len(ops), "ts": time.strftime("%Y-%m-%dT%H:%M:%S%z")}
    verdicts = {}
    if a.mode in ("anon", "all-anon"):
        out["anon"], verdicts["anon"] = run_anon(a.base, ops)
        print(f"anon: n={out['anon']['n']} dist={out['anon']['dist']} indebidos={len(out['anon']['leaked'])}")
    if a.mode in ("cache", "all-anon"):
        out["cache"], verdicts["cache"] = run_cache(a.base)
        print(f"cache: {out['cache']['a'].get('cache')} / x-cache {out['cache']['a'].get('xcache')}, {out['cache']['b'].get('xcache')}")
    if a.mode in ("origin", "all-anon") and a.origin_ip:
        out["origin"], verdicts["origin"] = run_origin(a.origin_ip, a.db_host)
        print(f"origin: {out['origin']}")
    if a.mode == "roles":
        out["roles"], verdicts["roles"] = run_roles(a.base, ops, a.roles.split(","))
        print(f"roles: {out['roles'].get('dist') or out['roles'].get('error')}")
    Path(a.out).parent.mkdir(parents=True, exist_ok=True)
    Path(a.out).write_text(json.dumps(out, ensure_ascii=False, indent=1), encoding="utf-8")
    print("veredictos:", {k: ("cumple" if v else "no cumple") for k, v in verdicts.items()})
    return 0 if all(verdicts.values()) else 1


if __name__ == "__main__":
    sys.exit(main())
