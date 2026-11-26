"""CP-15: configuración del nodo por Shadow. Fuera de esquema -> 422; válida -> 202 y `in_sync` con reported = desired.

Uso: python tools/measure/cp-f1/cp15.py --mode prod [--minutes 4] [--changes 5]    (nodo: SPAZIA_CP15_NODE; requiere admin)
La flota emulada mantiene el nodo conectado mientras se sondea cada 0,25 s (resolución declarada). Cumple si todos los
inválidos dan 422, todos los válidos dan 202 y convergen. Sin Shadow (corrida local) la convergencia es «no evaluable».
"""
from __future__ import annotations

import sys
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import *  # noqa: E402,F403
from measurelib import control_load  # noqa: E402

INVALID = [("every_s=5 (< 30)", {"publishing": {"every_s": 5}}), ("every_s=99999 (> 3600)", {"publishing": {"every_s": 99999}}),
           ("on_change no booleano", {"publishing": {"on_change": "si"}}), ("página de pantalla con mayúsculas", {"display": {"pages": ["Temp"]}})]


def evaluate(invalid: list[int], valid: list[dict], shadow_available: bool) -> dict:
    inv_ok = sum(s == 422 for s in invalid)
    acc = [v for v in valid if v["put_status"] == 202]
    conv = [v for v in acc if v["final"] == "in_sync"]
    if not invalid or not valid:
        verdict = "no evaluable"
    elif inv_ok == len(invalid) and len(acc) == len(valid) and (len(conv) == len(acc) or not shadow_available):
        verdict = "cumple" if shadow_available else "no evaluable (sin Shadow: solo el contrato 422/202)"
    else:
        verdict = "no cumple"
    return {"invalid_422": inv_ok, "invalid_n": len(invalid), "accepted": len(acc), "valid_n": len(valid), "converged": len(conv), "verdict": verdict}


def selftest() -> int:
    ok = [{"put_status": 202, "final": "in_sync"}] * 3
    assert evaluate([422, 422], ok, True)["verdict"] == "cumple"
    assert evaluate([422, 200], ok, True)["verdict"] == "no cumple"
    assert evaluate([422], ok[:2] + [{"put_status": 202, "final": "timeout"}], True)["verdict"] == "no cumple"
    assert evaluate([422], ok, False)["verdict"].startswith("no evaluable")
    assert evaluate([], ok, True)["verdict"] == "no evaluable"
    print("autoprueba CP-15: ok (datos sintéticos, no es medición)")
    return 0


def main() -> int:
    ap = base_parser("CP-15", 4)
    ap.add_argument("--changes", type=int, default=5)
    a = ap.parse_args()
    if a.selftest:
        return selftest()
    check_duration(a)
    node, out, api = node_of(a, "15"), out_dir(a, "15"), admin_api()
    fleet, _ = launch_fleet(a, node, out, a.minutes, [])
    time.sleep(15)  # el nodo se conecta y publica su `reported` inicial
    cur = api.request("GET", f"/api/v1/nodes/{node['uuid']}/config")
    shadow = cur["status"] == 200
    base = ((cur["body"] or {}).get("desired") or {}) if shadow else {}
    invalid = []
    for label, patch in INVALID:
        doc = {**base, "schema": "node-config/2", "version": int(base.get("version", 0)) + 1, **{k: {**base.get(k, {}), **v} for k, v in patch.items()}}
        invalid.append((label, api.request("PUT", f"/api/v1/nodes/{node['uuid']}/config", doc)["status"]))
    valid = [control_load.config_change(api, node["uuid"], i) for i in range(a.changes)]
    after = api.request("GET", f"/api/v1/nodes/{node['uuid']}/config")
    shadow = shadow or after["status"] == 200  # sin `desired` previo el GET da 404 hasta la primera orden válida
    cur = after if not shadow or cur["status"] != 200 else cur
    t = threading.Thread(target=fleet.communicate)
    t.start()
    t.join(timeout=a.minutes * 60 + 120)
    res = evaluate([s for _, s in invalid], valid, shadow)
    lat = sorted(float(v["latency_s"]) for v in valid if v["latency_s"] != "")
    rows = [("inválidos rechazados (422)", wilson_txt(res["invalid_422"], res["invalid_n"])), ("válidos aceptados (202)", wilson_txt(res["accepted"], res["valid_n"])),
            ("convergieron (in_sync)", wilson_txt(res["converged"], res["accepted"])),
            ("latencia de convergencia", f"n={len(lat)} máx={lat[-1]:.2f} s (sondeo 0,25 s)" if lat else "n=0"),
            ("Shadow disponible", "sí" if shadow else f"no (GET config devolvió {cur['status']})")]
    return report("CP-15", a.mode, a, rows, res["verdict"], out, {"invalid": invalid, "valid": valid, "eval": res})


if __name__ == "__main__":
    raise SystemExit(main())
