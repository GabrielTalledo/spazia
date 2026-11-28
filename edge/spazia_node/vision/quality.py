"""Bandera de calidad de cada muestra del conteo (FE-70, SPEC-024 R13): una sola, por precedencia de gravedad.

`error` (el detector falló) > `skipped` (sin captura) > `degraded_light` (escena oscura) > `fallback` (modelo de
respaldo) > `low_confidence` > `ok`. La confianza de la muestra es la media de las cajas contadas; sin cajas o sin
inferencia es nula («sin dato», nunca cero).
"""

from __future__ import annotations

from dataclasses import dataclass

from .detection import filter_detections
from .frames import Observation
from .params import VisionParams

FLAGS = ("ok", "low_confidence", "degraded_light", "skipped", "fallback", "error")
LOW_CONFIDENCE_MARGIN = 0.15  # [SUPUESTO] media de confianza a menos de 0,15 del umbral = muestra dudosa


@dataclass(frozen=True)
class Assessment:
    quality: str
    confidence: float | None
    detections: tuple


def assess(observation: Observation | None, params: VisionParams) -> Assessment:
    """Califica una observación (None = no hubo captura) con los parámetros vigentes."""
    if observation is None:
        return Assessment("skipped", None, ())
    if observation.detections is None:
        return Assessment("error", None, ())
    kept = tuple(filter_detections(observation.detections, params))
    confidence = round(sum(d.confidence for d in kept) / len(kept), 3) if kept else None
    if observation.light is not None and observation.light < params.light_min_lux_proxy:
        flag = "degraded_light"
    elif observation.fallback:
        flag = "fallback"
    elif confidence is not None and confidence < params.min_confidence + LOW_CONFIDENCE_MARGIN:
        flag = "low_confidence"
    else:
        flag = "ok"
    return Assessment(flag, confidence, kept)
