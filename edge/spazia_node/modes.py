"""Modos normal, evento y mantenimiento del nodo (SPEC-027 R15, D-06, D-28): el perfil que llega en el Shadow
`config` fija los intervalos y la plantilla de pantalla; el nodo informa el modo aplicado y avisa `mode_changed`.

El modo viaja solo por el Shadow del propio nodo (INV-06); la orden `set_mode` solo pide releerlo.
"""

from __future__ import annotations

from dataclasses import replace

from .config import NodeConfig

MODES = ("normal", "event", "maintenance")
# El delta del Shadow no trae las claves borradas: estos bloques llegan completos y se reemplazan enteros.
REPLACED_KEYS = frozenset({"mode_profile"})
# Plantilla por modo cuando el deseado trae el modo sin perfil (mismos nombres que `display_template`).
_TEMPLATE_BY_MODE = {"normal": "standard", "event": "event", "maintenance": "maintenance"}
# Línea que la pantalla agrega a la página normal según la plantilla (texto para el público del espacio).
_TEMPLATE_LINES = {"standard": (), "event": ("Modo evento",), "maintenance": ("En mantenimiento",)}


def apply_mode(config: NodeConfig, desired: dict) -> NodeConfig:
    """Aplica `mode` y `mode_profile` sobre la configuración ya traducida de node-config/2.

    Sin perfil rigen los intervalos del documento; con perfil, `reading_interval_s` fija el periodo de `readings`
    en el horario activo, `heartbeat_interval_s` el del latido y `capture_interval_s` el del conteo (ausente: pausa).
    """
    mode = desired.get("mode", "normal")
    profile = desired.get("mode_profile")
    if not isinstance(profile, dict):
        return replace(
            config, mode=mode, mode_profile_version=None, display_template=_TEMPLATE_BY_MODE[mode], vision_paused=False
        )
    capture = profile.get("capture_interval_s")
    return replace(
        config,
        mode=mode,
        mode_profile_version=profile["version"],
        publish_every_s=profile["reading_interval_s"],
        heartbeat_every_s=profile["heartbeat_interval_s"],
        vision_every_s=capture if capture is not None else config.vision_every_s,
        vision_paused=capture is None,
        display_template=profile["display_template"],
    )


def mode_key(config: NodeConfig) -> tuple[str, int | None]:
    """Lo que identifica un modo aplicado: un cambio de modo o de versión del perfil se avisa con `mode_changed`."""
    return config.mode, config.mode_profile_version


def mode_changed_detail(config: NodeConfig) -> dict:
    """Detalle de `mode_changed` (event.v1); sin perfil la versión es 0, la mínima del contrato."""
    return {"mode": config.mode, "profile_version": config.mode_profile_version or 0}


def template_lines(config: NodeConfig) -> list[str]:
    return list(_TEMPLATE_LINES[config.display_template])
