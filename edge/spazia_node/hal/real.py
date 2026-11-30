"""Controladores del nodo físico. En F0 no hay hardware: fallan con un mensaje claro hasta que F1 los implemente."""

from __future__ import annotations

import asyncio
import subprocess
import sys
from datetime import UTC, datetime

from .base import Buzzer, Clock, CountSample, CountSource, Display, EnvironmentSensor, mark_lines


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

    def is_synchronized(self) -> bool:
        """En Linux consulta NTP con timedatectl (03 §8); en otros sistemas supone hora válida."""
        if not sys.platform.startswith("linux"):
            return True
        try:
            out = subprocess.run(  # noqa: S603
                ["timedatectl", "show", "-p", "NTPSynchronized", "--value"],  # noqa: S607
                capture_output=True,
                text=True,
                timeout=2,
                check=False,
            )
        except (OSError, subprocess.SubprocessError):
            return False
        return out.stdout.strip() == "yes"


class RealEnvironmentSensor(EnvironmentSensor):
    def available(self) -> bool:
        return False

    def read(self) -> dict[str, float | None]:
        raise _missing("environment_sensor")


class RealDisplay(Display):
    def available(self) -> bool:
        return False

    def show(self, lines: list[str], style: str | None = None) -> None:
        """La pantalla real es de texto: el tipo de aviso viaja como marca al inicio (CAMBIO-017)."""
        self.text = mark_lines(lines, style)  # lo que escribirá el controlador de F1
        raise _missing("display")


class RealBuzzer(Buzzer):
    def available(self) -> bool:
        return False

    def beep(self, times: int = 1) -> None:
        raise _missing("buzzer")


class RealCountSource(CountSource):
    def available(self) -> bool:
        return False

    def capture(self) -> CountSample:
        raise _missing("count_source")
