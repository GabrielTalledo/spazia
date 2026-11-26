"""CP-18: telemetría del nodo publicada y graficada (RF-06): latidos del nodo en la lista y en la serie de métricas.

Uso: python tools/measure/cp-f1/cp18.py --mode prod [--minutes 6] [--expected-s 60]     (nodo: SPAZIA_CP18_NODE; admin)
Publicada: cada latido listado trae ts, uptime_s, cpu_pct, queue_depth y link_type, y el hueco máximo entre latidos es
<= 2 × el periodo esperado (60 s del emulador [SUPUESTO]; configurable) con al menos la mitad de los latidos esperados.
Graficada: la serie de `cpu_pct` y `queue_depth` devuelve puntos con valor (n > 0). La captura de la consola queda fuera
(la vista no existe en F1): [NO VERIFICADO] la parte visual de S + R.
"""
from __future__ import annotations

import sys
import time
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import *  # noqa: E402,F403

REQUIRED = ("ts", "uptime_s", "cpu_pct", "queue_depth", "link_type")


def _t(s: str) -> float:
    return datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp()


def evaluate(beats: list[dict], series: dict[str, list[dict]], minutes: int, expected_s: float = 60.0) -> dict:
    ts = sorted(_t(b["ts"]) for b in beats if b.get("ts"))
    gaps = [b - a for a, b in zip(ts, ts[1:], strict=False)]
    expected = int(minutes * 60 / expected_s)
    complete = sum(all(b.get(f) is not None for f in REQUIRED) for b in beats)
    graphed = {m: sum(p["n"] > 0 for p in pts) for m, pts in series.items()}
    ok = (bool(beats) and complete == len(beats) and len(beats) >= expected / 2 and max(gaps, default=0) <= 2 * expected_s
          and all(v > 0 for v in graphed.values()) and bool(graphed))
    return {"beats": len(beats), "expected": expected, "complete": complete, "max_gap_s": round(max(gaps, default=0), 1),
            "median_gap_s": round(sorted(gaps)[len(gaps) // 2], 1) if gaps else None, "graphed_points": graphed,
            "verdict": "cumple" if ok else "no cumple"}


def selftest() -> int:
    b = [{"ts": f"2026-11-26T10:{m:02d}:05Z", "uptime_s": m, "cpu_pct": 5.0, "queue_depth": 0, "link_type": "wifi"} for m in range(6)]
    s = {"cpu_pct": [{"n": 1}], "queue_depth": [{"n": 1}]}
    assert evaluate(b, s, 6)["verdict"] == "cumple"
    assert evaluate(b[:1] + b[4:], s, 6)["verdict"] == "no cumple"  # hueco de 3 min
    assert evaluate(b, {"cpu_pct": [{"n": 0}], "queue_depth": [{"n": 1}]}, 6)["verdict"] == "no cumple"
    assert evaluate([], s, 6)["verdict"] == "no cumple"
    print("autoprueba CP-18: ok (datos sintéticos, no es medición)")
    return 0


def main() -> int:
    ap = base_parser("CP-18", 6)
    ap.add_argument("--expected-s", type=float, default=60.0)
    a = ap.parse_args()
    if a.selftest:
        return selftest()
    check_duration(a)
    node, out, api = node_of(a, "18"), out_dir(a, "18"), admin_api()
    fleet, start = launch_fleet(a, node, out, a.minutes, [])
    fleet.communicate()
    time.sleep(15)
    rng = f"from={iso(start - 60_000)}&to={iso(start + (a.minutes + 1) * 60_000)}"
    beats = pages(api, f"/api/v1/nodes/{node['uuid']}/heartbeats?{rng}&limit=100")
    series = {}
    for m in ("cpu_pct", "queue_depth"):
        r = api.request("GET", f"/api/v1/nodes/{node['uuid']}/heartbeats/series?metric={m}&{rng}")
        series[m] = (r["body"] or {}).get("points", [])
    res = evaluate(beats, series, a.minutes, a.expected_s)
    rows = [("latidos recibidos / esperados", f"{res['beats']}/{res['expected']} (n={res['beats']})"), ("completos", f"{res['complete']}/{res['beats']}"),
            ("hueco entre latidos", f"mediana {res['median_gap_s']} s, máximo {res['max_gap_s']} s"), ("puntos graficables", res["graphed_points"]),
            ("captura de la consola", "[NO VERIFICADO] fuera de F1")]
    return report("CP-18", a.mode, a, rows, res["verdict"], out, {"beats": beats, "series": series, "eval": res})


if __name__ == "__main__":
    raise SystemExit(main())
