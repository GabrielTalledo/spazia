"""Fuente de cuadros del conteo (D-06): la misma interfaz con controlador real o simulado (SPEC-024 §2.1 H).

`detect()` entrega solo cajas y la luz media (el conteo y la validación nunca ven píxeles); `capture()` entrega además
el cuadro para la vista instantánea, que `capture.censor` censura en memoria antes de que salga del nodo (INV-07).
El simulado dibuja figuras sintéticas en cajas conocidas: nunca personas reales.
"""

from __future__ import annotations

import random
from abc import abstractmethod
from collections.abc import Callable
from dataclasses import dataclass

from ..hal.base import Device


@dataclass(frozen=True)
class Detection:
    """Caja de una persona detectada, en píxeles del cuadro de origen."""

    x: int
    y: int
    w: int
    h: int
    confidence: float


@dataclass
class Frame:
    """Cuadro RGB en memoria (3 bytes por píxel, por filas); nunca se escribe a disco."""

    width: int
    height: int
    pixels: bytearray


@dataclass(frozen=True)
class Observation:
    """Resultado de una inferencia; `detections` nulo = el detector falló (no se sabe dónde hay personas)."""

    detections: tuple[Detection, ...] | None
    light: float | None
    fallback: bool = False
    frame: Frame | None = None


class FrameSourceError(RuntimeError):
    """La cámara no entregó cuadro."""


class FrameSource(Device):
    @abstractmethod
    def detect(self) -> Observation:
        """Inferencia sin conservar el cuadro (conteo y validación)."""

    @abstractmethod
    def capture(self) -> Observation:
        """Inferencia con el cuadro, solo para la vista instantánea; lanza `FrameSourceError` sin cámara."""


class RealFrameSource(FrameSource):
    """Cámara del nodo de campo; sin el módulo de cámara instalado no está disponible (capabilities, D-28)."""

    def available(self) -> bool:
        return False

    def detect(self) -> Observation:
        raise FrameSourceError("cámara no disponible en este nodo")

    def capture(self) -> Observation:
        raise FrameSourceError("cámara no disponible en este nodo")


class SimulatedFrameSource(FrameSource):
    """Escena sintética: fondo en degradado y figuras de color en cajas pseudoaleatorias reproducibles por semilla."""

    def __init__(
        self,
        width: int = 640,
        height: int = 480,
        seed: int = 0,
        people: Callable[[], int] | None = None,
        light: float = 120.0,
    ) -> None:
        self.width = width
        self.height = height
        self.light = light
        self.fallback = False
        self.fail_detector = False  # inyecta la falla del detector (prueba de censor_failed)
        self.camera_up = True
        self._rng = random.Random(seed)
        self._people = people or (lambda: self._rng.randint(1, 8))
        self.last: tuple[Detection, ...] = ()

    def available(self) -> bool:
        return self.camera_up

    def _boxes(self) -> tuple[Detection, ...]:
        boxes = []
        for _ in range(max(self._people(), 0)):
            w = self._rng.randint(self.width // 20, self.width // 8)
            h = min(w * 2, self.height - 2)
            x, y = self._rng.randint(0, self.width - w - 1), self._rng.randint(0, self.height - h - 1)
            boxes.append(Detection(x, y, w, h, round(self._rng.uniform(0.4, 0.98), 3)))
        return tuple(boxes)

    def detect(self) -> Observation:
        if not self.camera_up:
            raise FrameSourceError("cámara desconectada")
        self.last = self._boxes()
        return Observation(None if self.fail_detector else self.last, self.light, self.fallback)

    def capture(self) -> Observation:
        seen = self.detect()
        return Observation(seen.detections, seen.light, seen.fallback, self._draw(self.last))

    def _draw(self, boxes: tuple[Detection, ...]) -> Frame:
        row = bytearray()
        for x in range(self.width):
            shade = 60 + (140 * x) // max(self.width - 1, 1)
            row += bytes((shade // 2, shade, 90))
        pixels = bytearray()
        for y in range(self.height):
            tint = (40 * y) // max(self.height - 1, 1)
            pixels += bytes(min(v + tint, 255) for v in row)
        for box in boxes:
            color = bytes((230, 180, 40))
            for y in range(box.y, box.y + box.h):
                start = (y * self.width + box.x) * 3
                pixels[start : start + box.w * 3] = color * box.w
        return Frame(self.width, self.height, pixels)
