"""Agregador por minuto y vigilante de umbrales (D-05, OC-01, INV-03).

Una variable sin muestras válidas sale con n = 0 y mean/min/max nulos, nunca 0. La plausibilidad por rango (D-06)
descarta valores imposibles. El cruce de umbral se evalúa sobre el flujo de muestras de 10 s, no sobre el minuto
sellado, para que una excepción posterior al sellado no se pierda (lección X-06 a X-08).
"""

from __future__ import annotations

from collections import deque
from dataclasses import dataclass, field
from datetime import datetime

# Rango físico plausible por variable del catálogo (R40) [SUPUESTO: se ajusta con la calibración de PV-09].
PLAUSIBLE_RANGE = {"temperature": (-20.0, 60.0), "relative_humidity": (0.0, 100.0), "uv_index": (0.0, 20.0)}
DEADBAND_FRACTION = 0.05  # banda muerta por defecto: 5 % del umbral [SUPUESTO]


def plausible(name: str, value: float) -> bool:
    low, high = PLAUSIBLE_RANGE.get(name, (float("-inf"), float("inf")))
    return low <= value <= high


@dataclass
class MinuteAggregator:
    variables: tuple[str, ...]
    rejected: int = 0
    _samples: dict[str, list[float]] = field(default_factory=dict)

    def __post_init__(self) -> None:
        self.reset()

    def reset(self) -> None:
        self._samples = {name: [] for name in self.variables}

    def add(self, sample: dict[str, float | None]) -> None:
        for name in self.variables:
            value = sample.get(name)
            if value is None:
                continue
            if plausible(name, float(value)):
                self._samples[name].append(float(value))
            else:
                self.rejected += 1

    def close_minute(self) -> dict[str, dict]:
        """Devuelve las estadísticas del minuto y reinicia la ventana."""
        values = {}
        for name, samples in self._samples.items():
            if samples:
                values[name] = {
                    "mean": round(sum(samples) / len(samples), 2),
                    "min": min(samples),
                    "max": max(samples),
                    "n": len(samples),
                }
            else:
                values[name] = {"mean": None, "min": None, "max": None, "n": 0}
        self.reset()
        return values


@dataclass(frozen=True)
class CrossingRule:
    variable: str
    threshold: float
    direction: str  # "above" (gte) o "below" (lte)
    deadband: float

    def beyond(self, value: float) -> bool:
        return value >= self.threshold if self.direction == "above" else value <= self.threshold

    def cleared(self, value: float) -> bool:
        """Volvió más allá de la banda muerta: rearma la regla."""
        if self.direction == "above":
            return value < self.threshold - self.deadband
        return value > self.threshold + self.deadband


def rules_from_config(offline_rules: list[dict]) -> list[CrossingRule]:
    """Convierte `alarms.offline_rules` de node-config/2 (`var` con `gte` o `lte`) en reglas de cruce."""
    rules = []
    for item in offline_rules:
        for key, direction in (("gte", "above"), ("lte", "below")):
            if key in item:
                threshold = float(item[key])
                band = float(item.get("deadband", max(abs(threshold) * DEADBAND_FRACTION, 0.1)))
                rules.append(CrossingRule(item["var"], threshold, direction, band))
    return rules


class ThresholdWatcher:
    """Regla de 2 de 3 muestras consecutivas más allá del umbral, con banda muerta para rearmar."""

    def __init__(self, rules: list[CrossingRule]) -> None:
        self.rules = rules
        self._recent: list[deque[tuple[float, datetime]]] = [deque(maxlen=3) for _ in rules]
        self._crossed: set[int] = set()

    def active(self) -> bool:
        """Hay al menos una regla cruzada que aún no se rearmó (la alarma local sigue vigente)."""
        return bool(self._crossed)

    def observe(self, sample: dict[str, float | None], at: datetime) -> list[dict]:
        """Devuelve los cruces nuevos (detalle de `threshold_crossed`) que provoca esta muestra."""
        events = []
        for index, rule in enumerate(self.rules):
            value = sample.get(rule.variable)
            if value is None or not plausible(rule.variable, float(value)):
                continue
            window = self._recent[index]
            window.append((float(value), at))
            if index in self._crossed:
                if sum(1 for v, _ in window if rule.cleared(v)) >= 2:
                    self._crossed.discard(index)
                continue
            beyond = sum(1 for v, _ in window if rule.beyond(v))
            if beyond >= 2 and rule.beyond(window[-1][0]):
                self._crossed.add(index)
                events.append(
                    {
                        "variable": rule.variable,
                        "value": window[-1][0],
                        "threshold": rule.threshold,
                        "direction": rule.direction,
                        "reading_ts": window[-1][1],
                    }
                )
        return events
