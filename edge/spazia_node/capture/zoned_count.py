"""Conteo operativo por zona con el conjunto del *Shadow* `zones` (FE-66, ADR-0024 P1 y P3, INV-03, INV-07).

Con un conjunto guardado, cada conteo de `occupancy` sale por zona: `zone_id` y `zone_version` del conjunto con que se
contó (el pedido o, si aún no llegó, el anterior) y `confidence` = media de las detecciones aceptadas en la zona, nula
sin detecciones o con `skipped` o `error` («sin dato», nunca 0). Sin conjunto devuelve None y el agente cuenta en la
zona configurada, como antes. Solo usa `detect()`: ningún cuadro sale de la fuente.
"""

from __future__ import annotations

from collections.abc import Callable

from ..vision.frames import FrameSource, FrameSourceError
from ..vision.params import VisionConfigError, parse_vision
from ..vision.quality import assess
from ..vision.zone_set import ZoneSet
from ..vision.zones import assign_by_zone

SKIP_REASONS = {"skipped": "camera_unavailable", "error": "detector_error"}


def _entry(zone, version: int, count: int | None, quality: str, confidence: float | None) -> dict:
    return {
        "zone_id": zone.zone_id,
        "zone_version": version,
        "count": count,
        "count_low": count,
        "count_high": count,
        "quality": quality,
        "skip_reason": SKIP_REASONS.get(quality),
        "confidence": confidence,
    }


def zoned_counts(
    source: FrameSource, vision: Callable[[], object], lookup: Callable[[int], ZoneSet | None]
) -> Callable[[], list[dict] | None]:
    """Función para `Agent.zoned_counts`: conteos por zona del minuto o None si no hay conjunto aplicable."""

    def counts() -> list[dict] | None:
        try:
            params = parse_vision(vision())
        except VisionConfigError:
            return None
        zone_set = lookup(params.zones_version) if params.enabled else None
        if zone_set is None or not zone_set.zones:
            return None
        try:
            seen = source.detect() if source.available() else None
        except FrameSourceError:
            seen = None
        rated = assess(seen, params)
        if rated.quality in SKIP_REASONS:
            return [_entry(z, zone_set.version, None, rated.quality, None) for z in zone_set.zones]
        found = assign_by_zone(list(rated.detections), list(zone_set.zones), getattr(source, "width", 320))
        entries = []
        for zone in zone_set.zones:
            seen_here = found[zone.name][:500]
            mean = round(sum(d.confidence for d in seen_here) / len(seen_here), 3) if seen_here else None
            entries.append(_entry(zone, zone_set.version, len(seen_here), rated.quality, mean))
        return entries

    return counts
