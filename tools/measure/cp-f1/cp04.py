"""CP-04: minuto sin dato. Con la falla `nulls` la serie trae mean/min/max nulos y n = 0, nunca 0 (INV-03).

Uso: python tools/measure/cp-f1/cp04.py --mode local|prod [--minutes 6] [--queue-url URL]   (nodo: SPAZIA_CP04_NODE)
Ventana de falla: minutos 1 a 3 desde el inicio de la flota (`nulls:start=1:duration=3`); `nulls` anula temperatura y UV y
deja la humedad. Cumple si en la ventana ningún minuto de temperatura trae un número (en particular 0), ninguno falta y
hay al menos uno nulo con n = 0; la humedad, de control, sigue con n > 0. Un minuto ausente (sin cubeta) no cumple:
el contrato dice que los huecos traen cubeta nula.
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import *  # noqa: E402,F403

FAULT_START_MIN, FAULT_MIN = 1, 3


def evaluate(points: list[dict], start_ms: int, control: list[dict] | None = None) -> dict:
    lo, hi = start_ms + FAULT_START_MIN * 60_000, start_ms + (FAULT_START_MIN + FAULT_MIN) * 60_000
    by_min = {}
    for p in points:
        by_min[int(datetime.fromisoformat(p["ts"].replace("Z", "+00:00")).timestamp() * 1000)] = p
    c = {"null_n0": 0, "zero": 0, "numeric": 0, "absent": 0, "null_with_n": 0}
    for t in range(lo, hi, 60_000):
        p = by_min.get(t)
        if p is None:
            c["absent"] += 1
        elif p["mean"] is None and p["min"] is None and p["max"] is None:
            c["null_n0" if p["n"] == 0 else "null_with_n"] += 1
        elif p["mean"] == 0 or p["min"] == 0 or p["max"] == 0:
            c["zero"] += 1
        else:
            c["numeric"] += 1
    ctrl = [p for p in (control or []) if lo <= int(datetime.fromisoformat(p["ts"].replace("Z", "+00:00")).timestamp() * 1000) < hi]
    c["control_with_data"], c["control_minutes"] = sum(p["n"] > 0 for p in ctrl), len(ctrl)
    ok = c["zero"] == 0 and c["numeric"] == 0 and c["absent"] == 0 and c["null_with_n"] == 0 and c["null_n0"] >= 1
    return {**c, "verdict": "cumple" if ok else "no cumple"}


def selftest() -> int:
    s = 1_700_000_040_000
    mk = lambda i, m, n: {"ts": iso(s + i * 60_000), "mean": m, "min": m, "max": m, "n": n}  # noqa: E731
    good = [mk(0, 20.0, 1)] + [mk(i, None, 0) for i in (1, 2, 3)] + [mk(4, 21.0, 1)]
    assert evaluate(good, s)["verdict"] == "cumple"
    assert evaluate([mk(0, 20.0, 1), mk(1, 0.0, 1), mk(2, None, 0), mk(3, None, 0)], s)["zero"] == 1
    assert evaluate([mk(0, 20.0, 1), mk(1, None, 0)], s)["absent"] == 2  # faltan cubetas: no cumple
    assert evaluate(good[:1] + [mk(i, 5.0, 1) for i in (1, 2, 3)], s)["verdict"] == "no cumple"
    print("autoprueba CP-04: ok (datos sintéticos, no es medición)")
    return 0


def main() -> int:
    ap = base_parser("CP-04", 6)
    a = ap.parse_args()
    if a.selftest:
        return selftest()
    check_duration(a)
    node, out, api = node_of(a, "04"), out_dir(a, "04"), admin_api()
    fleet, start = launch_fleet(a, node, out, a.minutes, [f"--fault=nulls:start={FAULT_START_MIN}:duration={FAULT_MIN}"])
    fleet.communicate()
    time.sleep(20)  # el núcleo cierra los minutos pendientes
    q = lambda v: api.request("GET", f"/api/v1/spaces/{node['space_id']}/series?variable={v}&granularity=minute&from={iso(start)}&to={iso(start + a.minutes * 60_000)}")  # noqa: E731
    t, h = q("temperature"), q("relative_humidity")
    if t["status"] != 200:
        return report("CP-04", a.mode, a, [("serie", f"GET devolvió {t['status']}")], "no evaluable", out, {})
    res = evaluate(t["body"]["points"], start, (h["body"] or {}).get("points", []))
    rows = [("ventana de falla", f"minutos {FAULT_START_MIN}–{FAULT_START_MIN + FAULT_MIN - 1} (n={FAULT_MIN} cubetas de temperatura)"),
            ("nulas con n=0", res["null_n0"]), ("con valor 0", res["zero"]), ("con otro número", res["numeric"]),
            ("ausentes", res["absent"]), ("humedad con dato en la ventana (control)", f"{res['control_with_data']}/{res['control_minutes']}")]
    return report("CP-04", a.mode, a, rows, res["verdict"], out, {"temperature": t["body"], "humidity": h["body"], "eval": res})


if __name__ == "__main__":
    raise SystemExit(main())
