"""Configuración local del nodo (D-06): un archivo JSON elige controlador real o simulado de cada interfaz."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path

INTERFACES = ("environment_sensor", "display", "buzzer", "count_source", "clock")


@dataclass
class NodeConfig:
    env: str = "dev"
    config_version: int = 1
    queue_high: int = 1000
    controllers: dict[str, str] = field(default_factory=lambda: {name: "simulated" for name in INTERFACES})

    @classmethod
    def load(cls, path: Path) -> NodeConfig:
        raw = json.loads(path.read_text(encoding="utf-8"))
        controllers = {name: "simulated" for name in INTERFACES}
        controllers.update(raw.get("controllers", {}))
        unknown = set(controllers) - set(INTERFACES)
        if unknown or not set(controllers.values()) <= {"real", "simulated"}:
            raise ValueError(f"selección de controladores inválida: {sorted(unknown) or controllers}")
        return cls(
            env=raw.get("env", "dev"),
            config_version=int(raw.get("config_version", 1)),
            queue_high=int(raw.get("queue_high", 1000)),
            controllers=controllers,
        )
