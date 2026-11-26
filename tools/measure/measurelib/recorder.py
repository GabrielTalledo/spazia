"""Publicador que registra marcas del emulador y añade el `traceparent` que el agente aún no emite.

El id de traza es el `msg_id` sin guiones (32 hex): determinista y único por mensaje. Es una marca del arnés (no cambia
el agente) y se declara en el retorno. Los reintentos de un mismo `msg_id` se cuentan en `attempts`.
"""
from __future__ import annotations

import csv
import time
from pathlib import Path

from spazia_node.publisher import Publisher

FIELDS = ["node_id", "kind", "msg_id", "trace", "reading_ts", "state", "command_id", "attempt", "t_pub_ms", "t_ack_ms", "ok"]


def trace_of(msg_id: str) -> str:
    return msg_id.replace("-", "")


def traceparent_of(msg_id: str) -> str:
    return f"00-{trace_of(msg_id)}-{trace_of(msg_id)[:16]}-01"


class Recorder:
    def __init__(self) -> None:
        self.rows: list[dict] = []
        self._attempts: dict[str, int] = {}

    def add(self, row: dict) -> None:
        self.rows.append(row)

    def write(self, path: Path) -> None:
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open("w", newline="", encoding="utf-8") as fh:
            w = csv.DictWriter(fh, FIELDS)
            w.writeheader()
            w.writerows(self.rows)


class TracingPublisher(Publisher):
    def __init__(self, inner: Publisher | None, node_id: str, rec: Recorder) -> None:
        self.inner, self.node_id, self.rec = inner, node_id, rec

    async def publish(self, topic: str, payload: dict) -> bool:
        kind = topic.rsplit("/", 1)[-1]
        msg_id = payload.get("msg_id", "")
        body = payload if "traceparent" in payload or not msg_id else {**payload, "traceparent": traceparent_of(msg_id)}
        n = self.rec._attempts[msg_id] = self.rec._attempts.get(msg_id, 0) + 1
        readings = payload.get("readings") or payload.get("counts") or [{}]
        t0 = int(time.time() * 1000)
        try:
            ok = await self.inner.publish(topic, body)  # type: ignore[union-attr]
        except Exception:
            ok = False
        self.rec.add({"node_id": self.node_id, "kind": kind, "msg_id": msg_id, "trace": trace_of(msg_id),
                      "reading_ts": readings[0].get("ts", payload.get("ts", "")), "state": payload.get("state", ""),
                      "command_id": payload.get("command_id", ""), "attempt": n, "t_pub_ms": t0,
                      "t_ack_ms": int(time.time() * 1000), "ok": int(bool(ok))})
        return ok
