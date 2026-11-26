"""Utilidades de los arneses de CP de F1: nodo y carpeta propios por CP, flota emulada, API y veredicto.

Cada CP lee su nodo de SPAZIA_CP<NN>_NODE="thing:uuid:space_id" (uno por CP: así corren en paralelo sin pisarse) y escribe
en <out-root>/cp-<id>/. Contra prod se usa el sumidero `iot`; en local, la cola de ingesta indicada con --queue-url.
Variables: SPAZIA_BASE_URL, SPAZIA_ADMIN_COOKIE o archivo SPAZIA_ADMIN_SESSION, y para prod SPAZIA_IOT_ENDPOINT,
SPAZIA_NODE_CERT_DIR, SPAZIA_IOT_ENVIRONMENT. Nunca imprime cookies ni claves.
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
import time
from datetime import UTC, datetime, timedelta
from pathlib import Path

HERE = Path(__file__).resolve().parent
MEASURE = HERE.parent
sys.path.insert(0, str(MEASURE))
from measurelib import stats  # noqa: E402
from measurelib.api import Api  # noqa: E402

LABEL = {"prod": "MEDIDO (nube prod, datos sintéticos, emulador a 1×, preliminar)",
         "local": "MEDIDO (local, datos sintéticos, emulador a 1×, corrida en seco)"}


def base_parser(cp: str, minutes: int) -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(prog=cp)
    ap.add_argument("--mode", choices=("local", "prod"), default="local")
    ap.add_argument("--minutes", type=int, default=minutes, help="tope 10 (CAMBIO-005); 15 solo con --abs15 y --reason")
    ap.add_argument("--abs15", action="store_true")
    ap.add_argument("--reason", default="")
    ap.add_argument("--queue-url", help="cola de ingesta (local); en prod no aplica")
    ap.add_argument("--node", help="thing:uuid:space_id (por defecto SPAZIA_CP<NN>_NODE)")
    ap.add_argument("--out-root", type=Path, default=Path(tempfile.gettempdir()) / "spazia-measure")
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--selftest", action="store_true", help="autoprueba del evaluador con datos sintéticos (no es medición)")
    return ap


def check_duration(a) -> None:
    if a.minutes > 15 or (a.minutes > 10 and not (a.abs15 and a.reason)):
        raise SystemExit("error: tope de 10 min por corrida (15 solo con --abs15 y --reason; nunca más): CAMBIO-005/DLT-042")


def node_of(a, num: str) -> dict:
    raw = a.node or os.environ.get(f"SPAZIA_CP{num}_NODE", "")
    parts = raw.split(":")
    if len(parts) != 3:
        raise SystemExit(f"error: falta el nodo propio de este CP: SPAZIA_CP{num}_NODE=thing:uuid:space_id")
    return {"thing": parts[0], "uuid": parts[1], "space_id": parts[2]}


def out_dir(a, cp: str) -> Path:
    d = a.out_root / f"cp-{cp}"
    d.mkdir(parents=True, exist_ok=True)
    return d


def admin_api() -> Api:
    return Api(os.environ.get("SPAZIA_BASE_URL", "http://127.0.0.1:8080"), "SPAZIA_ADMIN_COOKIE")


def launch_fleet(a, node: dict, out: Path, minutes: int, extra: list[str] | None = None, on_change: int = 1) -> tuple[subprocess.Popen, int]:
    """Lanza la flota (un nodo) y espera `START <ms>`; devuelve (proceso, inicio en ms)."""
    cmd = [sys.executable, "-X", "utf8", str(MEASURE / "measurelib" / "fleet_runner.py"), "--sink", "local-queue" if a.mode == "local" else "iot",
           "--nodes", "1", "--node-ids", node["thing"], "--minutes", str(minutes), "--seed", str(a.seed), "--on-change", str(on_change),
           "--out", str(out)] + (["--queue-url", a.queue_url or ""] if a.mode == "local" else []) + (extra or [])
    p = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    first = p.stdout.readline()
    if not first.startswith("START"):
        raise SystemExit("la flota no arrancó: " + (first + (p.stdout.read() or ""))[:300])
    return p, int(first.split()[1])


def iso(ms: float) -> str:
    return datetime.fromtimestamp(ms / 1000, UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def pages(api: Api, path: str, key: str = "items", limit: int = 20) -> list[dict]:
    """Recorre las páginas con cursor (sin imprimir nada)."""
    out, cursor = [], None
    for _ in range(limit):
        sep = "&" if "?" in path else "?"
        r = api.request("GET", path + (f"{sep}cursor={cursor}" if cursor else ""))
        body = r["body"] or {}
        out += body.get(key, [])
        cursor = body.get("next_cursor")
        if not cursor:
            break
    return out


def report(cp: str, mode: str, a, rows: list[tuple[str, object]], verdict: str, out: Path, raw: dict) -> int:
    """Salida <= 20 líneas: rótulo, parámetros, cifras con su n, veredicto; el crudo va a `result.json`."""
    (out / "result.json").write_text(json.dumps({"cp": cp, "mode": mode, "verdict": verdict, "rows": rows, "raw": raw}, indent=1, default=str), encoding="utf-8")
    print(f"{cp} · {LABEL[mode]} · semilla={a.seed} min={a.minutes}")
    for k, v in rows:
        print(f"  {k}: {v}")
    print(f"  VEREDICTO: {verdict}   (crudos en {out})")
    return 0 if verdict.startswith("cumple") else 2


def wilson_txt(k: int, n: int) -> str:
    if n == 0:
        return "n=0 (sin muestras)"
    lo, hi = stats.wilson(k, n)
    return f"{k}/{n} = {k / n:.3f} (Wilson 95 %: {lo:.3f}–{hi:.3f})" + (" [pocas muestras]" if n < 30 else "")


def wait_until(ms: float) -> None:
    time.sleep(max(0.0, ms / 1000 - time.time()))

