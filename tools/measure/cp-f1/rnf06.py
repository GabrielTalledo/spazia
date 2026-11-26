"""RNF-06 con falla `duplicate`: el mismo `msg_id` publicado N >= 100 veces deja exactamente un evento almacenado.

Uso: python tools/measure/cp-f1/rnf06.py --mode prod [--repeats 100] [--core-log ARCHIVO]   (nodo: SPAZIA_CP06_NODE; admin)
La flota publica a los 20 s un evento `node_started` y lo repite N veces (3 msg/s, bajo el límite de 5/s de R27 que se aplica antes de deduplicar) con el mismo `msg_id` (inject.json guarda el
id). Se cuentan en /nodes/{id}/events los eventos de ese tipo con `detail.detail.probe = repeat`: debe haber exactamente 1.
Proporción descartada = (N − (almacenados − 1)) / N con Wilson. Los descartes que el núcleo cuenta en
`ingest_duplicates_total` no se exponen por HTTP: con --core-log se cuentan además las líneas de duplicado del
registro (formato SUPUESTO: línea con «duplicate» y el msg_id). Sin eso, el contador queda [NO VERIFICADO].
"""
from __future__ import annotations

import json
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from common import *  # noqa: E402,F403


def evaluate(stored: int, repeats: int, published: int, logged_duplicates: int | None) -> dict:
    discarded = max(0, repeats - (stored - 1)) if stored >= 1 else 0
    ok = repeats >= 100 and stored == 1 and published >= repeats + 1
    return {"stored": stored, "repeats": repeats, "published": published, "discarded": discarded,
            "logged_duplicates": logged_duplicates,
            "verdict": "cumple" if ok else ("no evaluable (N < 100 o publicación incompleta)" if repeats < 100 or published < repeats + 1 else "no cumple")}


def selftest() -> int:
    assert evaluate(1, 100, 101, None)["verdict"] == "cumple"
    assert evaluate(2, 100, 101, None)["verdict"] == "no cumple"
    assert evaluate(0, 100, 101, None)["verdict"] == "no cumple"
    assert evaluate(0, 100, 101, None)["discarded"] == 0
    assert evaluate(1, 50, 51, None)["verdict"].startswith("no evaluable")
    assert evaluate(1, 100, 80, None)["verdict"].startswith("no evaluable")
    print("autoprueba RNF-06: ok (datos sintéticos, no es medición)")
    return 0


def main() -> int:
    ap = base_parser("RNF-06", 3)
    ap.add_argument("--repeats", type=int, default=100)
    ap.add_argument("--core-log", type=Path)
    a = ap.parse_args()
    if a.selftest:
        return selftest()
    check_duration(a)
    node, out, api = node_of(a, "06"), out_dir(a, "06"), admin_api()
    fleet, start = launch_fleet(a, node, out, a.minutes, ["--inject-repeat", str(a.repeats), "--inject-at", "20"])
    fleet.communicate()
    time.sleep(20)
    inj = json.loads((out / "inject.json").read_text(encoding="utf-8")) if (out / "inject.json").exists() else {}
    rng = f"from={iso(start - 60_000)}&to={iso(start + (a.minutes + 1) * 60_000)}&kind=node_started"
    events = pages(api, f"/api/v1/nodes/{node['uuid']}/events?{rng}&limit=100")
    stored = sum(1 for e in events if ((e.get("detail") or {}).get("detail") or {}).get("probe") == "repeat")
    logged = None
    if a.core_log and a.core_log.exists() and inj.get("msg_id"):
        logged = sum(1 for ln in a.core_log.read_text(encoding="utf-8", errors="replace").splitlines() if inj["msg_id"] in ln and "duplicate" in ln.lower())
    res = evaluate(stored, a.repeats, int(inj.get("published", 0)), logged)
    rows = [("mensajes publicados con el mismo msg_id", f"{res['published']} (1 original + {a.repeats} repeticiones)"), ("eventos almacenados", res["stored"]),
            ("repeticiones descartadas", wilson_txt(res["discarded"], a.repeats)),
            ("duplicados en el registro del núcleo", logged if logged is not None else "[NO VERIFICADO] sin --core-log")]
    return report("RNF-06", a.mode, a, rows, res["verdict"], out, {"inject": inj, "events": events, "eval": res})


if __name__ == "__main__":
    raise SystemExit(main())
