"""Carga de control de PV-01 (LG-04): cambios de configuración y órdenes de pantalla a ritmo constante.

Convergencia = `PUT` aceptado -> `reported = desired` (`in_sync`); confirmación = `POST` aceptado -> estado terminal.
Se sondea cada `POLL_S` s: esa es la resolución de la medición y se declara. Requiere sesión de administrador
(las dos operaciones son de `admin` en el contrato). Salida: filas CSV crudas; nada de cookies.
"""
from __future__ import annotations

import csv
import threading
import time
from pathlib import Path

from .api import Api

POLL_S = 0.25
TERMINAL = ("succeeded", "failed", "expired")
FIELDS = ["kind", "node", "t0_ms", "put_status", "version_or_cmd", "final", "latency_s", "polls", "note"]
EVERY = (45, 60, 90)  # valores válidos de publishing.every_s (30..3600) que se alternan sin cambiar la cadencia de 60 s


def _poll(deadline: float, fn) -> tuple[object, int]:
    polls = 0
    while time.time() < deadline:
        polls += 1
        out = fn()
        if out is not None:
            return out, polls
        time.sleep(POLL_S)
    return None, polls


def config_change(api: Api, node: str, i: int, timeout_s: float = 20.0) -> dict:
    cur = api.request("GET", f"/api/v1/nodes/{node}/config")
    base = (cur["body"] or {}).get("desired") or {}
    version = int(base.get("version", 0)) + 1
    doc = {**base, "schema": "node-config/2", "version": version,
           "publishing": {**base.get("publishing", {}), "every_s": EVERY[i % len(EVERY)], "on_change": base.get("publishing", {}).get("on_change", True)}}
    put = api.request("PUT", f"/api/v1/nodes/{node}/config", doc)
    row = {"kind": "config", "node": node, "t0_ms": put["t_ms"], "put_status": put["status"], "version_or_cmd": version,
           "final": "", "latency_s": "", "polls": 0, "note": ""}
    if put["status"] != 202:
        row["note"] = f"PUT no aceptado ({put.get('error', put['status'])})"
        return row
    t0 = time.time()

    def synced():
        view = api.request("GET", f"/api/v1/nodes/{node}/config")["body"] or {}
        rep = view.get("reported") or {}
        return True if view.get("in_sync") and rep.get("config_version") == version else None

    ok, row["polls"] = _poll(t0 + timeout_s, synced)
    row["final"] = "in_sync" if ok else "timeout"
    row["latency_s"] = round(time.time() - t0, 3) if ok else ""
    return row


def display_command(api: Api, node: str, i: int, timeout_s: float = 20.0) -> dict:
    body = {"type": "display_message", "params": {"text": f"Medicion {i}", "severity": "info", "ttl_s": 5}}
    post = api.request("POST", f"/api/v1/nodes/{node}/commands", body)
    row = {"kind": "command", "node": node, "t0_ms": post["t_ms"], "put_status": post["status"], "version_or_cmd": "",
           "final": "", "latency_s": "", "polls": 0, "note": ""}
    if post["status"] != 202 or not post["body"]:
        row["note"] = f"POST no aceptado ({post.get('error', post['status'])})"
        return row
    cid = post["body"]["command_id"]
    row["version_or_cmd"] = cid
    t0 = time.time()

    def terminal():
        st = (api.request("GET", f"/api/v1/nodes/{node}/commands/{cid}")["body"] or {}).get("state")
        return st if st in TERMINAL else None

    st, row["polls"] = _poll(t0 + timeout_s, terminal)
    row["final"] = st or "timeout"
    row["latency_s"] = round(time.time() - t0, 3) if st == "succeeded" else ""
    return row


def run(api: Api, nodes: list[str], duration_s: float, n_config: int, n_cmd: int, out: Path, stop: threading.Event) -> list[dict]:
    """Reparte `n_config` cambios y `n_cmd` órdenes a ritmo constante durante `duration_s` (nodos por turnos)."""
    rows: list[dict] = []
    plan = [(duration_s * (k + 0.5) / n_config, "config", k) for k in range(n_config)]
    plan += [(duration_s * (k + 0.5) / n_cmd + 0.7, "command", k) for k in range(n_cmd)]
    plan.sort()
    t_start = time.time()
    for when, kind, k in plan:
        if stop.wait(max(0.0, t_start + when - time.time())):
            break
        node = nodes[k % len(nodes)]
        rows.append(config_change(api, node, k) if kind == "config" else display_command(api, node, k))
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, FIELDS)
        w.writeheader()
        w.writerows(rows)
    return rows
