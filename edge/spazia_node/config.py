"""Configuración del nodo (D-06, node-config/2): selección de controladores y parámetros de cadencia y alarmas.

El archivo local elige controlador real o simulado de cada interfaz; el resto lo aplica el Shadow `config` (R34).
"""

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
    # Cadencia (03 D-05, OC-01, DLT-034): valores por defecto de node-config/2.
    read_every_s: int = 10
    publish_every_s: int = 60
    idle_every_s: int = 300
    heartbeat_every_s: int = 300
    vision_every_s: int = 60
    on_change: bool = True
    active: str = "07:00-22:00"
    tz: str = "America/Lima"
    offline_rules: list[dict] = field(default_factory=list)
    local_display: bool = True  # alarma local en la pantalla y con el zumbador (node-config/2, alarms)
    local_sound: bool = True
    # Niveles de ocupación (cambio de nivel = envío inmediato) [SUPUESTO: límites medio y alto].
    occupancy_levels: tuple[int, int] = (10, 25)
    # Posición del cabezal y la cámara, con la forma de `mount` de shadow-reported (D-28).
    mount: dict = field(default_factory=dict)
    # Modo del nodo y su perfil (SPEC-027 R15): sin perfil rigen los intervalos de node-config/2.
    mode: str = "normal"
    mode_profile_version: int | None = None
    display_template: str = "standard"
    vision_paused: bool = False  # `capture_interval_s` nulo o ausente en el perfil: visión en pausa

    @classmethod
    def load(cls, path: Path) -> NodeConfig:
        return cls.from_dict(json.loads(path.read_text(encoding="utf-8")))

    @classmethod
    def from_dict(cls, raw: dict) -> NodeConfig:
        """Archivo local del nodo: entorno, controladores y `mount`; lo demás llega por el Shadow `config`."""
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
            mount=raw.get("mount", {}),
        )
