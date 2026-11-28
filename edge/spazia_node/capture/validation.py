"""Sesión de validación del conteo en el nodo (FE-69, SPEC-024 R11 y §7.3 P3, ADR-0024 P3, INV-01, INV-07).

`run_validation_capture` corre en segundo plano: la orden se acusa al iniciar y no retiene la cola de órdenes, así que
`capture_snapshot` sigue disponible; una segunda validación simultánea responde `busy`. Muestrea durante `duration_s`
cada `every_s`, cuenta por zona con el conjunto vigente y encola el resultado en la cola local como `validation.v1`,
en partes de hasta 60 muestras (Basic Ingest, `kind = validation`). Solo viajan conteos, banderas y confianza.
"""

from __future__ import annotations

import asyncio
import re
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import datetime, timedelta

from ..commands import CommandError
from ..envelope import utc_iso
from ..hal.base import Clock
from ..vision.frames import FrameSource, FrameSourceError
from ..vision.params import VisionConfigError, VisionParams, parse_vision
from ..vision.quality import assess
from ..vision.zone_set import ZoneSet
from ..vision.zones import Zone, count_by_zone, whole_frame

MAX_SAMPLES = 720
PART_SAMPLES = 60  # validation.v1: samples 1..60 por parte (≈ 57 KB, bajo el límite de 128 KB de MQTT)
_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

PartSink = Callable[[dict], Awaitable[None]]  # encola una parte (cuerpo de validation.v1 sin sobre) y la envía
ZoneLookup = Callable[[int], "ZoneSet | list[Zone] | None"]


def sample_count(duration_s: int, every_s: int) -> int:
    """Muestras de la ventana: una cada `every_s` desde el inicio, sin pasar de su fin ni del tope del contrato."""
    return max(1, min(duration_s // every_s, MAX_SAMPLES))


def part_count(samples: int) -> int:
    return -(-samples // PART_SAMPLES)


def check_params(params: dict) -> tuple[int, int]:
    """(duration_s, every_s) según command.v1; `invalid_command` si faltan o salen de rango."""
    duration_s, every_s, session_id = params.get("duration_s"), params.get("every_s"), params.get("session_id")
    valid = (
        isinstance(session_id, str) and _UUID.match(session_id)
        and isinstance(duration_s, int) and not isinstance(duration_s, bool) and 60 <= duration_s <= 3600
        and isinstance(every_s, int) and not isinstance(every_s, bool) and 5 <= every_s <= 60
    )  # fmt: skip
    if not valid:
        raise CommandError("invalid_command", "Parámetros de validación fuera de command.v1")
    return duration_s, every_s


def resolve_zones(found: ZoneSet | list[Zone] | None, wanted: int) -> tuple[list[Zone] | None, int]:
    """Zonas con que se cuenta y la versión que se declara: la del conjunto guardado, que puede ser la anterior."""
    if isinstance(found, ZoneSet):
        return list(found.zones), found.version
    return found, wanted


@dataclass
class Session:
    command_id: str
    session_id: str
    params: VisionParams
    zones: list[Zone] | None
    zones_version: int
    start: datetime
    duration_s: int
    every_s: int

    def part(self, number: int, parts: int, samples: list[dict]) -> dict:
        return {
            "command_id": self.command_id,
            "session_id": self.session_id,
            "window_start": utc_iso(self.start),
            "window_end": utc_iso(self.start + timedelta(seconds=self.duration_s)),
            "zones_version": self.zones_version,
            "model": self.params.model,
            "part": number,
            "parts": parts,
            "samples": samples,
        }


@dataclass
class ValidationService:
    env: str
    node_id: str
    clock: Clock
    source: FrameSource
    vision: Callable[[], object]
    zones: ZoneLookup  # conjunto de la versión pedida (o el anterior); None si el nodo no tiene ninguno
    emit: PartSink
    _task: asyncio.Task | None = field(default=None, init=False, repr=False)

    def busy(self) -> bool:
        return self._task is not None and not self._task.done()

    def _params(self) -> VisionParams:
        try:
            params = parse_vision(self.vision())
        except VisionConfigError as error:
            raise CommandError("not_operational", f"Parámetros de conteo inválidos ({error.pointer})") from None
        if not params.enabled or not self.source.available():
            raise CommandError("not_operational", "El conteo del nodo no está operativo")
        return params

    def _sample(self, session: Session) -> dict:
        at = utc_iso(self.clock.now())
        try:
            seen = self.source.detect()
        except FrameSourceError:
            seen = None
        rated = assess(seen, session.params)
        counts: dict[str, int] = {}
        if rated.quality not in ("error", "skipped"):
            width, height = getattr(self.source, "width", 320), getattr(self.source, "height", 240)
            counts = count_by_zone(list(rated.detections), session.zones or [whole_frame(width, height)], width)
        return {"at": at, "counts": counts, "quality": rated.quality, "confidence": rated.confidence}

    async def run(self, command_id: str, params_in: dict) -> str:
        """Comprueba y lanza la sesión en segundo plano; el acuse final de la orden sale al iniciarla."""
        duration_s, every_s = check_params(params_in)
        if self.busy():
            raise CommandError("busy", "Hay otra validación en curso")
        params = self._params()
        zones, version = resolve_zones(self.zones(params.zones_version), params.zones_version)
        session = Session(
            command_id, params_in["session_id"], params, zones, version, self.clock.now(), duration_s, every_s
        )
        total = sample_count(duration_s, every_s)
        self._task = asyncio.ensure_future(self._capture(session, total))
        return f"Validación iniciada: {total} muestras en {part_count(total)} partes"

    async def _capture(self, session: Session, total: int) -> None:
        """Muestrea y encola cada parte al completarse: lo ya medido sobrevive a un corte (INV-01)."""
        parts, chunk, number = part_count(total), [], 0
        for index in range(total):
            if index:
                await self.clock.sleep(session.every_s)
            chunk.append(self._sample(session))
            if len(chunk) == PART_SAMPLES or index == total - 1:
                number += 1
                await self.emit(session.part(number, parts, chunk))
                chunk = []

    async def wait(self) -> None:
        """Espera la sesión en curso (pruebas y cierre ordenado)."""
        if self._task is not None:
            await self._task
