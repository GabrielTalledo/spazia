"""Conteo por zona (FE-66, RF-21): polígonos en píxeles de la imagen de configuración (160 a 320 px de ancho).

Cada persona se asigna por el punto de apoyo de su caja (centro del borde inferior), que es el que pisa la zona del
suelo; las coordenadas se escalan del ancho de referencia del polígono al ancho del cuadro.
"""

from __future__ import annotations

import re
from dataclasses import dataclass

from .frames import Detection

_NAME = re.compile(r"^[a-z0-9_-]{1,40}$")
MAX_ZONES = 20


@dataclass(frozen=True)
class Zone:
    name: str
    polygon_px: tuple[tuple[int, int], ...]
    active: bool = True
    image_width_px: int = 320
    zone_id: str | None = None  # UUID de la zona del espacio (zone-set/1); None en la zona única `all`

    def __post_init__(self) -> None:
        if not _NAME.match(self.name):
            raise ValueError(f"nombre de zona inválido: {self.name!r}")
        if not 3 <= len(self.polygon_px) <= 32:
            raise ValueError("el polígono debe tener de 3 a 32 puntos")
        if not 160 <= self.image_width_px <= 320:
            raise ValueError("ancho de referencia fuera de 160..320")


def contains(polygon: tuple[tuple[float, float], ...], x: float, y: float) -> bool:
    """Punto en polígono por cruce de rayos (incluye polígonos no convexos)."""
    inside = False
    j = len(polygon) - 1
    for i, (xi, yi) in enumerate(polygon):
        xj, yj = polygon[j]
        if (yi > y) != (yj > y) and x < (xj - xi) * (y - yi) / (yj - yi) + xi:
            inside = not inside
        j = i
    return inside


def assign_by_zone(detections: list[Detection], zones: list[Zone], frame_width: int) -> dict[str, list[Detection]]:
    """Detecciones de cada zona activa; una persona fuera de toda zona no queda en ninguna."""
    active = [z for z in zones if z.active][:MAX_ZONES]
    found: dict[str, list[Detection]] = {zone.name: [] for zone in active}
    for zone in active:
        scale = frame_width / zone.image_width_px
        polygon = tuple((px * scale, py * scale) for px, py in zone.polygon_px)
        found[zone.name] = [d for d in detections if contains(polygon, d.x + d.w / 2, d.y + d.h)]
    return found


def count_by_zone(detections: list[Detection], zones: list[Zone], frame_width: int) -> dict[str, int]:
    """Personas por zona activa (tope de 500 del contrato)."""
    return {name: min(len(seen), 500) for name, seen in assign_by_zone(detections, zones, frame_width).items()}


def whole_frame(width: int, height: int, name: str = "all") -> Zone:
    """Zona que cubre todo el cuadro (en la referencia de 320 px), para un nodo que aún no recibió polígonos."""
    bottom = -(-height * 320 // width) + 1  # el punto de apoyo puede caer en el borde inferior
    return Zone(name, ((0, 0), (321, 0), (321, bottom), (0, bottom)), True, 320)
