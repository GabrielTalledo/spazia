"""Escenarios del emulador (02 §8.4, DLT-022): perfiles fijos sobre el sensor y la fuente de conteo simulados.

La serie la fija la semilla del controlador; el escenario solo desplaza valores, así que la misma semilla y el mismo
escenario reproducen la misma serie. Los umbrales son [SUPUESTO] de LOTE-F1-08.
"""

from __future__ import annotations

from dataclasses import dataclass, field


@dataclass(frozen=True)
class Scenario:
    name: str
    offsets: dict[str, float] = field(default_factory=dict)  # desplazamiento por variable ambiental
    crowd: float = 1.0  # multiplicador del conteo


SCENARIOS = {
    "normal_day": Scenario("normal_day"),
    "heat_wave": Scenario("heat_wave", {"temperature": 4.0, "relative_humidity": -8.0, "uv_index": 1.0}),
    "occupancy_peak": Scenario("occupancy_peak", crowd=1.8),
    "event": Scenario("event", {"temperature": 1.0}, crowd=2.2),
    "overcast": Scenario("overcast", {"temperature": -2.0, "relative_humidity": 10.0, "uv_index": -2.5}),
}
DEFAULT_SCENARIO = "normal_day"


class ScenarioState:
    """Escenario vigente de un nodo; se puede cambiar en caliente (la interfaz lo hace con `set`)."""

    def __init__(self, name: str = DEFAULT_SCENARIO) -> None:
        self.current = SCENARIOS[name]

    def set(self, name: str) -> None:
        if name not in SCENARIOS:
            raise ValueError(f"escenario desconocido: {name}")
        self.current = SCENARIOS[name]

    def offsets(self) -> dict[str, float]:
        return self.current.offsets

    def crowd(self) -> float:
        return self.current.crowd
