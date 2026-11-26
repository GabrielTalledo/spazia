"""Recolector de registros por salto (Ecuación 4.1, DLT-020). Une por `traceparent` (id de traza de 32 hex).

Formato esperado (tarea 1 de LOTE-F1-11) [SUPUESTO hasta ver el registro real]: una línea JSON o `clave=valor` con
`hop` (ingest | sqs_sent | consumer_recv | commit | notify | sse_send), `traceparent` y una marca en ms (`t_ms`,
`ts_ms` o, en CloudWatch, la marca del evento). Las líneas que no encajan se cuentan y se descartan.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
from pathlib import Path

HOPS = ("ingest", "sqs_sent", "consumer_recv", "commit", "notify", "sse_send")
_KV = re.compile(r'(\w+)=("[^"]*"|\S+)')
_TP = re.compile(r"00-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}")


def parse_line(line: str, event_ms: int | None = None) -> list[dict]:
    """Marcas de una línea: una por cada `traceparent` (el envío SSE de una ventana puede traer varios)."""
    fields: dict = {}
    i = line.find("{")
    if i >= 0:
        try:
            fields = json.loads(line[i:])
        except ValueError:
            fields = {}
    if not fields:
        fields = {k: v.strip('"') for k, v in _KV.findall(line)}
    hop = fields.get("hop") or fields.get("salto") or fields.get("stage")
    raw = fields.get("traceparents") or fields.get("traceparent") or fields.get("trace_id") or ""
    items = raw if isinstance(raw, list) else str(raw).replace(";", ",").split(",")
    t = fields.get("t_ms") or fields.get("ts_ms") or event_ms
    out = []
    if hop in HOPS and t is not None:
        for tp in items:
            m = _TP.search(str(tp))
            trace = m.group(1) if m else (tp.strip() if re.fullmatch(r"[0-9a-f]{32}", str(tp).strip()) else None)
            if trace:
                out.append({"trace": trace, "hop": hop, "t_ms": int(float(t)), "version": fields.get("version")})
    return out


def from_file(path: Path, since_ms: int = 0) -> tuple[list[dict], int]:
    marks, bad = [], 0
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        r = [m for m in parse_line(line) if m["t_ms"] >= since_ms]
        marks += r
        bad += 0 if r or "traceparent" not in line else 1
    return marks, bad


def from_cloudwatch(group: str, since_ms: int, until_ms: int) -> tuple[list[dict], int]:
    """CloudWatch Logs con el perfil de lectura (`AWS_PROFILE`, por defecto `aws`); salida paginada."""
    exe = shutil.which("aws")
    if not exe:
        raise RuntimeError("aws CLI no disponible: sin él no hay marcas por salto del núcleo")
    env = {**os.environ, "AWS_PROFILE": os.environ.get("AWS_PROFILE", "aws")}
    marks, bad, token = [], 0, None
    while True:
        cmd = [exe, "logs", "filter-log-events", "--log-group-name", group, "--start-time", str(since_ms),
               "--end-time", str(until_ms), "--filter-pattern", '"traceparent"', "--output", "json"]
        if token:
            cmd += ["--next-token", token]
        out = subprocess.run(cmd, capture_output=True, text=True, env=env, timeout=120)
        if out.returncode != 0:
            raise RuntimeError("aws logs falló: " + out.stderr.strip().splitlines()[-1][:160])
        doc = json.loads(out.stdout)
        for ev in doc.get("events", []):
            r = parse_line(ev["message"], ev.get("timestamp"))
            marks += r
            bad += 0 if r else 1
        token = doc.get("nextToken")
        if not token:
            return marks, bad


def by_trace(marks: list[dict]) -> dict[str, dict[str, int]]:
    """trace -> hop -> primera marca (ms)."""
    out: dict[str, dict[str, int]] = {}
    for m in marks:
        out.setdefault(m["trace"], {}).setdefault(m["hop"], m["t_ms"])
    return out
