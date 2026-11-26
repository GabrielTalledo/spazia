"""CP-16 / LG-04: órdenes a un nodo cortado. Todas deben vencer (`expired`) y ninguna ejecutarse al volver el enlace.

Uso: python tools/measure/cp-f1/cp16.py --mode prod [--orders 20]       (nodo: SPAZIA_CP16_NODE; requiere admin)
Cronología (≈ 5 min): la flota corta el enlace en 10 s y lo restablece tras `--cut-for` (por defecto 240 s: las 20
órdenes tardan ≈ 130 s en enviarse al ritmo real de la API, más la vigencia interactiva de 60 s y el margen del
barrido; con 150 s las últimas órdenes seguían vigentes al volver el enlace y se ejecutaban, lo cual es correcto y
no un fallo del producto). Se envían N >= 20 órdenes `display_message` espaciadas 2 s; se sondea cada
2 s hasta estado terminal; tras el regreso del enlace se espera 40 s y se vuelve a leer cada orden. Cumple si las N
terminan `expired` y ninguna pasó a `received`/`executing`/`succeeded`. Se reporta Wilson sobre N.
"""
from __future__ import annotations

import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import *  # noqa: E402,F403

EXECUTED = ("received", "executing", "succeeded")
TERMINAL = ("succeeded", "failed", "expired")


def evaluate(before: list[str], after: list[str], min_orders: int = 20) -> dict:
    n = len(before)
    expired = sum(s == "expired" for s in before)
    executed = sum(s in EXECUTED for s in before + after)
    stale = sum(b == "expired" and a != "expired" for b, a in zip(before, after, strict=False))
    ok = n >= min_orders and expired == n and executed == 0 and stale == 0
    return {"n": n, "expired": expired, "executed": executed, "changed_after_return": stale,
            "verdict": "cumple" if ok else ("no evaluable (n < 20)" if n < min_orders else "no cumple")}


def selftest() -> int:
    assert evaluate(["expired"] * 20, ["expired"] * 20)["verdict"] == "cumple"
    assert evaluate(["expired"] * 19 + ["sent"], ["expired"] * 20)["verdict"] == "no cumple"
    assert evaluate(["expired"] * 20, ["expired"] * 19 + ["succeeded"])["verdict"] == "no cumple"
    assert evaluate(["expired"] * 5, ["expired"] * 5)["verdict"].startswith("no evaluable")
    print("autoprueba CP-16: ok (datos sintéticos, no es medición)")
    return 0


def main() -> int:
    ap = base_parser("CP-16", 6)
    ap.add_argument("--orders", type=int, default=20)
    ap.add_argument("--cut-for", type=float, default=240.0)
    ap.add_argument("--pace", type=float, default=2.0, help="segundos entre órdenes (la API limita la tasa: 429)")
    a = ap.parse_args()
    if a.selftest:
        return selftest()
    check_duration(a)
    node, out, api = node_of(a, "16"), out_dir(a, "16"), admin_api()
    fleet, start = launch_fleet(a, node, out, a.minutes, ["--cut-at", "10", "--cut-for", str(a.cut_for)])
    wait_until(start + 14_000)  # ya cortado
    ids, rows = [], []
    for i in range(a.orders):
        r = api.request("POST", f"/api/v1/nodes/{node['uuid']}/commands", {"type": "display_message", "params": {"text": f"CP16 {i}", "severity": "info", "ttl_s": 5}})
        rows.append({"i": i, "post": r["status"], "t_ms": r["t_ms"]})
        if r["status"] == 202 and r["body"]:
            ids.append(r["body"]["command_id"])
        time.sleep(a.pace)
    state = lambda cid: ((api.request("GET", f"/api/v1/nodes/{node['uuid']}/commands/{cid}")["body"]) or {}).get("state", "?")  # noqa: E731
    deadline = time.time() + 150
    before = {}
    while len(before) < len(ids) and time.time() < deadline:
        for cid in ids:
            if cid not in before and (s := state(cid)) in TERMINAL:
                before[cid] = s
        time.sleep(2)
    before_l = [before.get(c, state(c)) for c in ids]
    wait_until(start + (10 + a.cut_for) * 1000 + 40_000)  # enlace de vuelta + 40 s
    after_l = [state(c) for c in ids]
    fleet.communicate()
    res = evaluate(before_l, after_l, a.orders)
    rej = sum(r["post"] != 202 for r in rows)
    out_rows = [("órdenes aceptadas (202)", f"{len(ids)}/{a.orders}" + (f"; rechazadas {rej}" if rej else "")),
                ("vencidas (expired)", wilson_txt(res["expired"], res["n"])), ("ejecutadas", res["executed"]),
                ("cambiaron tras el regreso", res["changed_after_return"]), ("estados antes", dict((s, before_l.count(s)) for s in set(before_l)))]
    return report("CP-16", a.mode, a, out_rows, res["verdict"], out, {"posts": rows, "before": before_l, "after": after_l, "eval": res})


if __name__ == "__main__":
    raise SystemExit(main())
