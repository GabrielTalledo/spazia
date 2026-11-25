"""Las 5 interfaces del agente (D-06): sensor ambiental, pantalla, zumbador, fuente de conteo y reloj."""

from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass
from datetime import datetime

VARIABLES = ("temperature", "humidity", "uv_index")


@dataclass(frozen=True)
class CountSample:
    """Resultado de una captura de conteo; `count` nulo significa «sin dato» (INV-03)."""

    count: int | None
    low: int | None
    high: int | None
    quality: str
    skip_reason: str | None = None


class Clock(ABC):
    @abstractmethod
    def now(self) -> datetime:
        """Instante actual en UTC."""

    @abstractmethod
    async def sleep(self, seconds: float) -> None: ...


class EnvironmentSensor(ABC):
    @abstractmethod
    def read(self) -> dict[str, float | None]:
        """Una muestra por variable; None si el sensor no entregó dato (nunca 0 inventado)."""


class Display(ABC):
    @abstractmethod
    def show(self, lines: list[str]) -> None: ...


class Buzzer(ABC):
    @abstractmethod
    def beep(self, times: int = 1) -> None: ...


class CountSource(ABC):
    @abstractmethod
    def capture(self) -> CountSample: ...
