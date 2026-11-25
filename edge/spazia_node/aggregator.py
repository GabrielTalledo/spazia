"""Agregador por minuto (D-05, INV-03): una variable sin muestras sale con n = 0 y mean/min/max nulos, nunca 0."""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass
class MinuteAggregator:
    variables: tuple[str, ...]
    _samples: dict[str, list[float]] = field(default_factory=dict)

    def __post_init__(self) -> None:
        self.reset()

    def reset(self) -> None:
        self._samples = {name: [] for name in self.variables}

    def add(self, sample: dict[str, float | None]) -> None:
        for name in self.variables:
            value = sample.get(name)
            if value is not None:
                self._samples[name].append(float(value))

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
