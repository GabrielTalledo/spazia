"""Sobre v1 de los mensajes del nodo (SPEC-002, INV-06): sin node_id, space_id, kind ni received_at en el cuerpo.

Genera UUIDv7 propio (RFC 9562) porque Python 3.12 no lo trae; el orden temporal sirve de clave de deduplicación.
"""

from __future__ import annotations

import os
from datetime import UTC, datetime

_FORBIDDEN = ("space_id", "node_id", "kind", "received_at")


class UuidV7Generator:
    """Genera UUIDv7 monótonos: dentro del mismo milisegundo, un contador de 12 bits conserva el orden."""

    def __init__(self) -> None:
        self._last_ms = -1
        self._counter = 0

    def next(self, now: datetime) -> str:
        ms = int(now.timestamp() * 1000)
        if ms <= self._last_ms:
            ms = self._last_ms
            self._counter += 1
            if self._counter > 0xFFF:  # desborde: avanza un milisegundo lógico
                ms += 1
                self._counter = 0
        else:
            self._counter = int.from_bytes(os.urandom(2), "big") & 0x3FF
        self._last_ms = ms
        rand_b = int.from_bytes(os.urandom(8), "big") & ((1 << 62) - 1)
        value = (ms << 80) | (0x7 << 76) | (self._counter << 64) | (0b10 << 62) | rand_b
        h = f"{value:032x}"
        return f"{h[:8]}-{h[8:12]}-{h[12:16]}-{h[16:20]}-{h[20:]}"


def utc_iso(moment: datetime) -> str:
    """RFC 3339 en UTC con sufijo Z y sin fracciones."""
    return moment.astimezone(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def minute_iso(moment: datetime) -> str:
    """Inicio de minuto exacto en UTC (ventana de agregación)."""
    return moment.astimezone(UTC).strftime("%Y-%m-%dT%H:%M:00Z")


def build_message(
    generator: UuidV7Generator,
    now: datetime,
    config_version: int,
    reason: str,
    body: dict,
    traceparent: str | None = None,
) -> dict:
    """Arma el mensaje completo: sobre v1 más el cuerpo propio del tipo. Rechaza campos prohibidos en el cuerpo."""
    clash = [name for name in _FORBIDDEN if name in body]
    if clash:
        raise ValueError(f"campos prohibidos en el cuerpo (INV-06): {clash}")
    message = {
        "v": 1,
        "msg_id": generator.next(now),
        "sent_at": utc_iso(now),
        "config_version": config_version,
        "reason": reason,
    }
    if traceparent:
        message["traceparent"] = traceparent
    message.update(body)
    return message
