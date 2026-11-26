"""Fallas inyectables del emulador (02 §8.4): especificación, ventanas y controladores que las aplican.

Cada falla vive en la capa que le corresponde sin saltarse al agente: sensor, reloj y huecos aquí; duplicados,
desconexión y ráfaga en `transport.emulation`. Al terminar la ventana todo vuelve a la normalidad.
"""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta

from ..hal.base import VARIABLES, Clock, EnvironmentSensor

KINDS = ("disconnect", "duplicates", "gaps", "nulls", "clock_skew", "burst", "sensor_failure")
DEFAULT_DURATION_MIN = 1.0
DEFAULT_BURST_RATE = 10.0  # mensajes por segundo [SUPUESTO]: por encima del límite de 5 de R27
DEFAULT_SKEW_S = 300
_NULLED = ("temperature", "uv_index")  # variables que `nulls` deja sin dato; la humedad sigue (no todas)


@dataclass(frozen=True)
class FaultSpec:
    kind: str
    node: int | None = None  # base 1; None = toda la flota
    start: float = 0.0  # minutos del reloj del emulador desde el inicio
    duration: float = DEFAULT_DURATION_MIN
    rate: float = DEFAULT_BURST_RATE
    offset_s: float = DEFAULT_SKEW_S

    def covers(self, node: int, minute: float) -> bool:
        return (self.node in (None, node)) and self.start <= minute < self.start + self.duration


def parse_fault(text: str) -> FaultSpec:
    """`KIND[:node=N][:start=M][:duration=M][:rate=R][:offset_s=S]`; lanza ValueError con mensaje claro."""
    kind, *options = text.split(":")
    if kind not in KINDS:
        raise ValueError(f"falla desconocida «{kind}»; válidas: {', '.join(KINDS)}")
    values: dict = {}
    for option in options:
        key, sep, raw = option.partition("=")
        if not sep or key not in ("node", "start", "duration", "rate", "offset_s"):
            raise ValueError(f"opción de falla no válida: «{option}»")
        try:
            values[key] = int(raw) if key == "node" else float(raw)
        except ValueError:
            raise ValueError(f"valor no numérico en «{option}»") from None
    spec = FaultSpec(kind, **values)
    if (spec.node is not None and spec.node < 1) or spec.start < 0 or spec.duration <= 0 or spec.rate <= 0:
        raise ValueError(f"valores fuera de rango en la falla «{text}»")
    return spec


class FaultPlan:
    """Fallas de la flota; la interfaz agrega con `add` y consulta con `active`."""

    def __init__(self, specs: list[FaultSpec] | None = None) -> None:
        self.specs: list[FaultSpec] = list(specs or [])

    def add(self, spec: FaultSpec) -> None:
        self.specs.append(spec)

    def find(self, kind: str, node: int, minute: float) -> FaultSpec | None:
        return next((s for s in self.specs if s.kind == kind and s.covers(node, minute)), None)

    def active(self, kind: str, node: int, minute: float) -> bool:
        return self.find(kind, node, minute) is not None


class FaultyClock(Clock):
    """Reloj del nodo con `clock_skew`: la hora que ve el agente se desplaza durante la ventana."""

    def __init__(self, inner: Clock, offset: Callable[[], float]) -> None:
        self.inner = inner
        self._offset = offset

    def now(self) -> datetime:
        return self.inner.now() + timedelta(seconds=self._offset())

    async def sleep(self, seconds: float) -> None:
        await self.inner.sleep(seconds)

    def is_synchronized(self) -> bool:
        return self.inner.is_synchronized()


class FaultySensor(EnvironmentSensor):
    """`nulls`: algunas variables sin dato; `sensor_failure`: el equipo no responde y el agente avisa (guarda HAL)."""

    def __init__(self, inner: EnvironmentSensor, nulls: Callable[[], bool], failed: Callable[[], bool]) -> None:
        self.inner = inner
        self._nulls = nulls
        self._failed = failed

    def available(self) -> bool:
        return not self._failed()

    def read(self) -> dict[str, float | None]:
        sample = self.inner.read()
        if self._nulls():
            for name in _NULLED:
                sample[name] = None
        return {name: sample.get(name) for name in VARIABLES}
