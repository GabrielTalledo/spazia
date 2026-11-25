"""Capa de abstracción de hardware: cinco interfaces con controlador real y simulado (D-06, R34).

`Controllers` reúne el juego elegido por el archivo local; la salud del equipo (latido) se inyecta igual.
"""

from __future__ import annotations

from dataclasses import dataclass, field

from ..telemetry import HealthProbe, StaticHealth
from .base import Buzzer, Clock, CountSource, Display, EnvironmentSensor


@dataclass
class Controllers:
    clock: Clock
    sensor: EnvironmentSensor
    display: Display
    buzzer: Buzzer
    counter: CountSource
    health: HealthProbe = field(default_factory=StaticHealth)
