"""Parámetros del conteo según el esquema que publica esta versión del agente (FE-67, SPEC-024 R2, vision-config v1).

El núcleo valida antes de publicar; el nodo vuelve a validar para no aplicar nunca un valor fuera de su capacidad, y
toma los valores por omisión del contrato para los campos opcionales ausentes.
"""

from __future__ import annotations

import re
from dataclasses import dataclass

from .params_schema import AGENT_PARAMS_SCHEMA

_MODEL = re.compile(r"^[a-z0-9_-]{1,40}@\d+\.\d+\.\d+$")
REQUIRED = ("enabled", "every_s", "model", "zones_version")


@dataclass(frozen=True)
class SnapshotParams:
    blur_sigma: float = 8.0
    box_padding_px: int = 6
    jpeg_quality: int = 60


@dataclass(frozen=True)
class VisionParams:
    enabled: bool
    every_s: int
    model: str
    zones_version: int
    min_confidence: float = 0.35
    nms_iou: float = 0.45
    input_size: int = 320
    min_box_px: int = 12
    max_detections: int = 150
    light_min_lux_proxy: float = 40.0
    smoothing_window: int = 3
    snapshot: SnapshotParams = SnapshotParams()


class VisionConfigError(ValueError):
    """Bloque `vision` inválido; `pointer` es el puntero JSON del primer campo que falla (como el 422 del núcleo)."""

    def __init__(self, pointer: str, message: str) -> None:
        super().__init__(f"{pointer}: {message}")
        self.pointer = pointer
        self.message = message


def _is_number(value: object, integer: bool) -> bool:
    if isinstance(value, bool):
        return False
    return isinstance(value, int) if integer else isinstance(value, int | float)


def _check_field(pointer: str, value: object, rule: dict) -> str | None:
    """Motivo del rechazo de un valor según su regla del esquema del agente, o None si cumple."""
    if "enum" in rule:
        return None if value in rule["enum"] and not isinstance(value, bool) else f"debe ser uno de {rule['enum']}"
    kind = rule.get("type")
    if kind == "boolean":
        return None if isinstance(value, bool) else "debe ser verdadero o falso"
    if kind == "string":
        return None if isinstance(value, str) and _MODEL.match(value) else "referencia de modelo inválida"
    if not _is_number(value, kind == "integer"):
        return "debe ser entero" if kind == "integer" else "debe ser numérico"
    if value < rule.get("minimum", value) or value > rule.get("maximum", value):
        return f"fuera de rango [{rule.get('minimum')}, {rule.get('maximum')}]"
    return None


def check_vision(block: object, schema: dict = AGENT_PARAMS_SCHEMA) -> list[VisionConfigError]:
    """Todas las fallas del bloque frente al esquema del agente, con su puntero (`/vision/...`)."""
    if not isinstance(block, dict):
        return [VisionConfigError("/vision", "debe ser un objeto")]
    errors = [VisionConfigError(f"/vision/{name}", "es obligatorio") for name in REQUIRED if name not in block]
    rules = schema["properties"]
    for name, value in block.items():
        pointer = f"/vision/{name}"
        if name not in rules:
            errors.append(VisionConfigError(pointer, "campo desconocido"))
        elif name == "snapshot":
            errors.extend(_check_snapshot(value, rules["snapshot"]))
        elif reason := _check_field(pointer, value, rules[name]):
            errors.append(VisionConfigError(pointer, reason))
    return errors


def _check_snapshot(value: object, rule: dict) -> list[VisionConfigError]:
    if not isinstance(value, dict):
        return [VisionConfigError("/vision/snapshot", "debe ser un objeto")]
    errors = []
    for name, item in value.items():
        pointer = f"/vision/snapshot/{name}"
        if name not in rule["properties"]:
            errors.append(VisionConfigError(pointer, "campo desconocido"))
        elif reason := _check_field(pointer, item, rule["properties"][name]):
            errors.append(VisionConfigError(pointer, reason))
    return errors


def parse_vision(block: object) -> VisionParams:
    """Parámetros listos para el conteo; lanza `VisionConfigError` con el primer campo inválido."""
    errors = check_vision(block)
    if errors:
        raise errors[0]
    data = dict(block)
    snapshot = SnapshotParams(**data.pop("snapshot", {}))
    return VisionParams(**data, snapshot=snapshot)
