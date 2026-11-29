"""Sobre v1 de los mensajes del nodo (SPEC-002, INV-06): sin node_id, space_id, kind ni received_at en el cuerpo.

Genera UUIDv7 propio (RFC 9562) porque Python 3.12 no lo trae; el orden temporal sirve de clave de deduplicación.
"""

from __future__ import annotations

import os
import re
from datetime import UTC, datetime

_FORBIDDEN = ("space_id", "node_id", "kind", "received_at")

# `reason` permitido por tipo (DLT-034): readings solo periodic y backfill; occupancy, además, on_change.
KIND_REASONS = {
    "readings": {"periodic", "backfill"},
    "occupancy": {"periodic", "on_change", "backfill"},
    "heartbeat": {"periodic", "on_change", "backfill", "on_demand"},
    "event": {"periodic", "on_change", "backfill", "on_demand"},
    "ack": {"periodic", "on_change", "backfill", "on_demand"},
    "validation": {"on_demand", "backfill"},  # partes de una validación (validation.v1, ADR-0024 P3)
    "csr": {"on_demand"},  # solicitud de firma en la rotación de certificado (cert-csr.v1, ADR-0028)
}
_UUID7 = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
_UTC_TS = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,6})?Z$")
_TRACEPARENT = re.compile(r"^00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$")
_REQUIRED_BY_KIND = {
    "readings": ("readings",),
    "occupancy": ("counts",),
    "heartbeat": ("ts", "queue_depth", "agent_version"),
    "event": ("code", "ts", "detail"),
    "ack": ("command_id", "attempt", "state", "code", "detail"),
    "validation": ("command_id", "session_id", "zones_version", "model", "part", "parts", "samples"),
    "csr": ("rotation_id", "csr_pem"),
}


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


def check_message(kind: str, message: dict) -> None:
    """Comprobación del sobre y de los campos propios del tipo antes de encolar (R31); lanza ValueError.

    Es la verificación mínima en tiempo de ejecución; el esquema completo lo prueba la CI con `contracts/schemas`.
    """
    if kind not in KIND_REASONS:
        raise ValueError(f"tipo de mensaje desconocido: {kind}")
    clash = [name for name in _FORBIDDEN if name in message]
    if clash:
        raise ValueError(f"campos prohibidos (INV-06): {clash}")
    if message.get("v") != 1 or not isinstance(message.get("config_version"), int) or message["config_version"] < 0:
        raise ValueError("sobre inválido: v o config_version")
    if not _UUID7.match(str(message.get("msg_id", ""))):
        raise ValueError("msg_id no es un UUIDv7")
    if not _UTC_TS.match(str(message.get("sent_at", ""))):
        raise ValueError("sent_at no es RFC 3339 en UTC")
    if message.get("reason") not in KIND_REASONS[kind]:
        raise ValueError(f"reason {message.get('reason')!r} no permitido para {kind}")
    if "traceparent" in message and not _TRACEPARENT.match(str(message["traceparent"])):
        raise ValueError("traceparent inválido")
    missing = [name for name in _REQUIRED_BY_KIND[kind] if name not in message]
    if missing:
        raise ValueError(f"faltan campos de {kind}: {missing}")
