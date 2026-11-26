"""CP-19: interfaz web del nodo emulado (RF-29): flota, escenarios, velocidad y fallas por la API del emulador (`--ui`).

Uso: python tools/measure/cp-f1/cp19.py [--minutes 1]      (no necesita nube ni nodo: arranca su propio emulador local)
Arranca `python -m spazia_node.emulator --ui --port 0` (sumidero de archivo, sin red), lee el token del arranque (efímero,
no se imprime) y comprueba: 401 sin token; GET flota 200; POST flota 2 nodos 201; 51 nodos 422; escenario válido 200 e
inválido 422; velocidad 10 -> 200 y 100 -> 422; falla válida 202 e inválida 422.
La réplica visual de la pantalla se verifica aparte con Playwright (e2e del emulador) [NO VERIFICADO aquí].
"""
from __future__ import annotations

import json
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import *  # noqa: E402,F403


def evaluate(checks: list[tuple[str, int, int]]) -> dict:
    bad = [(n, got, want) for n, got, want in checks if got != want]
    return {"n": len(checks), "ok": len(checks) - len(bad), "failed": bad, "verdict": "cumple" if checks and not bad else "no cumple"}


def selftest() -> int:
    assert evaluate([("a", 200, 200), ("b", 422, 422)])["verdict"] == "cumple"
    r = evaluate([("a", 200, 200), ("b", 200, 422)])
    assert r["verdict"] == "no cumple" and r["failed"] == [("b", 200, 422)]
    assert evaluate([])["verdict"] == "no cumple"
    print("autoprueba CP-19: ok (datos sintéticos, no es medición)")
    return 0


def call(base: str, method: str, path: str, token: str | None, body=None) -> tuple[int, object]:
    h = {"content-type": "application/json"}
    if token:
        h["X-Emulator-Token"] = token
    req = urllib.request.Request(base + path, data=json.dumps(body).encode() if body is not None else None, headers=h, method=method)
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            return r.status, json.loads(r.read() or b"null")
    except urllib.error.HTTPError as e:
        return e.code, None


def main() -> int:
    ap = base_parser("CP-19", 1)
    a = ap.parse_args()
    if a.selftest:
        return selftest()
    out = out_dir(a, "19")
    p = subprocess.Popen([sys.executable, "-X", "utf8", "-m", "spazia_node.emulator", "--ui", "--port", "0", "--nodes", "1", "--out", str(Path(tempfile.mkdtemp()))],
                         cwd=str(MEASURE.parent.parent / "edge"), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    try:
        m = None
        for _ in range(40):
            line = p.stdout.readline()
            m = re.search(r"http://([\d.]+):(\d+)/\?token=(\S+)", line)
            if m:
                break
        if not m:
            return report("CP-19", "local", a, [("arranque", "el emulador no imprimió su enlace")], "no evaluable", out, {})
        base, token = f"http://{m.group(1)}:{m.group(2)}", m.group(3)
        C = []
        C.append(("sin token: 401", call(base, "GET", "/api/fleet", None)[0], 401))
        C.append(("token inválido: 401", call(base, "GET", "/api/fleet", "x")[0], 401))
        C.append(("GET flota: 200", call(base, "GET", "/api/fleet", token)[0], 200))
        C.append(("crear flota de 2 nodos: 201", call(base, "POST", "/api/fleet", token, {"nodes": 2, "scenario": "heat_wave", "seed": 1})[0], 201))
        C.append(("crear flota de 51 nodos: 422", call(base, "POST", "/api/fleet", token, {"nodes": 51})[0], 422))
        C.append(("crear flota de 0 nodos: 422", call(base, "POST", "/api/fleet", token, {"nodes": 0})[0], 422))
        C.append(("escenario válido: 200", call(base, "POST", "/api/scenario", token, {"scenario": "overcast"})[0], 200))
        C.append(("escenario inexistente: 422", call(base, "POST", "/api/scenario", token, {"scenario": "no_existe"})[0], 422))
        C.append(("velocidad 10×: 200", call(base, "POST", "/api/speed", token, {"factor": 10})[0], 200))
        C.append(("velocidad 100×: 422", call(base, "POST", "/api/speed", token, {"factor": 100})[0], 422))
        C.append(("falla válida: 202", call(base, "POST", "/api/faults", token, {"kind": "gaps", "node": 1, "start_s": 0, "duration_s": 60})[0], 202))
        C.append(("falla desconocida: 422", call(base, "POST", "/api/faults", token, {"kind": "no_existe"})[0], 422))
        fleet = call(base, "GET", "/api/fleet", token)[1] or {}
        C.append(("la flota refleja 2 nodos y el escenario elegido", int(len(fleet.get("nodes", [])) == 2 and fleet.get("scenario") == "overcast"), 1))
        res = evaluate(C)
        rows = [("comprobaciones", wilson_txt(res["ok"], res["n"])), ("fallidas", res["failed"] or "ninguna"), ("réplica de la pantalla", "[NO VERIFICADO] e2e aparte")]
        return report("CP-19", "local", a, rows, res["verdict"], out, {"checks": C})
    finally:
        p.kill()


if __name__ == "__main__":
    raise SystemExit(main())
