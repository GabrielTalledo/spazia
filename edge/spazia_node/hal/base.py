"""Las 5 interfaces del agente (D-06, R34): sensor ambiental, pantalla, zumbador, fuente de conteo y reloj.

Cada una tiene un controlador real y uno simulado; `available()` alimenta `capabilities` del Shadow (D-28). La fuente
de conteo solo entrega números (INV-07): ninguna interfaz expone imágenes al agente.
"""

from __future__ import annotations

from abc import ABC, abstractmethod
from dataclasses import dataclass
from datetime import datetime

VARIABLES = ("temperature", "relative_humidity", "uv_index")


@dataclass(frozen=True)
class CountSample:
    """Resultado de una captura de conteo; `count` nulo significa «sin dato» (INV-03)."""

    count: int | None
    low: int | None
    high: int | None
    quality: str
    skip_reason: str | None = None
    confidence: float | None = None  # media de las detecciones aceptadas; nula sin dato, nunca 0 (ADR-0024 P3)


NO_COUNT_STATS = {"inference_p95_ms": None, "valid_capture_ratio": None}  # sin cámara: métricas nulas


def is_available(device: object) -> bool:
    """`available()` del controlador; uno que solo implementa la interfaz original se toma como operativo (CP-04)."""
    probe = getattr(device, "available", None)
    return bool(probe()) if callable(probe) else True


def variables_of(sensor: object) -> tuple[str, ...]:
    """Variables que mide el sensor; sin el atributo, las del catálogo del nodo."""
    return tuple(getattr(sensor, "variables", VARIABLES))


class Device:
    def available(self) -> bool:
        """Operativo en este nodo; un controlador real sin hardware devuelve False (capabilities)."""
        return True


class Clock(Device, ABC):
    @abstractmethod
    def now(self) -> datetime:
        """Instante actual en UTC."""

    @abstractmethod
    async def sleep(self, seconds: float) -> None:
        """Toda espera del agente pasa por aquí (reloj inyectable en las pruebas)."""

    def is_synchronized(self) -> bool:
        """Hora válida (NTP sincronizado o RTC con pila); sin ella el agente no agrega ni encola (SD-05)."""
        return True


class EnvironmentSensor(Device, ABC):
    variables: tuple[str, ...] = VARIABLES

    @abstractmethod
    def read(self) -> dict[str, float | None]:
        """Una muestra por variable; None si el sensor no entregó dato (nunca 0 inventado)."""


class Display(Device, ABC):
    @abstractmethod
    def show(self, lines: list[str], style: str | None = None) -> None:
        """Dibuja las líneas; `style` es el tipo de aviso (CAMBIO-017) o None para la página normal."""


class Buzzer(Device, ABC):
    @abstractmethod
    def beep(self, times: int = 1) -> None: ...


class CountSource(Device, ABC):
    @abstractmethod
    def capture(self) -> CountSample: ...

    def stats(self) -> dict[str, float | None]:
        """Métricas del conteo para el latido; nulas si no hay cámara (heartbeat v1)."""
        return {"inference_p95_ms": None, "valid_capture_ratio": None}


# Marca de texto por tipo de aviso para pantallas solo de texto (CAMBIO-017): ASCII corto para caber en 21 columnas.
TEXT_MARKS = {"announcement": ">> ", "info": "i ", "caution": "! ", "warning": "!! ", "alert": "!!! "}


def mark_lines(lines: list[str], style: str | None) -> list[str]:
    """Antepone la marca del tipo a la primera línea; sin estilo (o desconocido), las líneas quedan igual."""
    mark = TEXT_MARKS.get(style or "", "")
    if not lines or not mark:
        return list(lines)
    return [mark + lines[0], *lines[1:]]
