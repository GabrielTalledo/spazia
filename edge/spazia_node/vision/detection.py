"""Filtrado de detecciones con los parámetros del conteo (FE-67): confianza, tamaño mínimo, NMS y tope.

Se aplica igual en el conteo, la validación y la censura, para que la imagen tape lo mismo que se cuenta y algo más:
la censura usa las cajas con confianza baja también (tapar de más es seguro; tapar de menos no, INV-07).
"""

from __future__ import annotations

from .frames import Detection
from .params import VisionParams


def iou(a: Detection, b: Detection) -> float:
    """Intersección sobre unión de dos cajas."""
    ix = max(0, min(a.x + a.w, b.x + b.w) - max(a.x, b.x))
    iy = max(0, min(a.y + a.h, b.y + b.h) - max(a.y, b.y))
    inter = ix * iy
    union = a.w * a.h + b.w * b.h - inter
    return inter / union if union > 0 else 0.0


def non_max_suppression(boxes: list[Detection], threshold: float) -> list[Detection]:
    """Conserva la caja de mayor confianza entre las que se solapan más que `threshold`."""
    kept: list[Detection] = []
    for box in sorted(boxes, key=lambda d: d.confidence, reverse=True):
        if all(iou(box, other) <= threshold for other in kept):
            kept.append(box)
    return kept


def filter_detections(raw: tuple[Detection, ...], params: VisionParams) -> list[Detection]:
    """Cajas que cuentan: confianza ≥ `min_confidence`, lado ≥ `min_box_px`, NMS con `nms_iou` y `max_detections`."""
    sized = [d for d in raw if d.confidence >= params.min_confidence and min(d.w, d.h) >= params.min_box_px]
    return non_max_suppression(sized, params.nms_iou)[: params.max_detections]


def boxes_to_censor(raw: tuple[Detection, ...]) -> list[Detection]:
    """Toda caja candidata se tapa, sin umbral de confianza ni tamaño (R8: bloque opaco sobre cada persona)."""
    return [d for d in raw if d.w > 0 and d.h > 0]
