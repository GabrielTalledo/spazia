"""Controladores del nodo físico. En F0 no hay hardware: fallan con un mensaje claro hasta que F1 los implemente."""

from __future__ import annotations

import asyncio
from datetime import UTC, datetime

from .base import Buzzer, Clock, CountSample, CountSource, Display, EnvironmentSensor


class HardwareUnavailableError(RuntimeError):
    pass


def _missing(name: str) -> HardwareUnavailableError:
    return HardwareUnavailableError(f"el controlador real de {name} aún no está disponible; usa «simulated»")


class SystemClock(Clock):
    """Reloj real: es el único controlador real que ya funciona."""

    def now(self) -> datetime:
        return datetime.now(UTC)

    async def sleep(self, seconds: float) -> None:
        await asyncio.sleep(seconds)


class RealEnvironmentSensor(EnvironmentSensor):
    def read(self) -> dict[str, float | None]:
        raise _missing("environment_sensor")


class RealDisplay(Display):
    def show(self, lines: list[str]) -> None:
        raise _missing("display")


class RealBuzzer(Buzzer):
    def beep(self, times: int = 1) -> None:
        raise _missing("buzzer")


class RealCountSource(CountSource):
    def capture(self) -> CountSample:
        raise _missing("count_source")
