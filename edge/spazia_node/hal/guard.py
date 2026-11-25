"""Guarda de los controladores (D-06, INV-03): una falla del equipo no tumba el agente.

Cada llamada al sensor, la pantalla, el zumbador o la fuente de conteo se protege: si el controlador no está
disponible o lanza, se devuelve «sin dato» (nulos, nunca 0) y se avisa una sola vez por racha de fallas.
"""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import replace

from .base import CountSample, is_available, variables_of

FaultSink = Callable[[str, dict], None]  # (código de event.v1, detalle)


class Guarded:
    """Envoltorio de un controlador: reenvía atributos y protege los métodos de operación."""

    def __init__(self, device: object, name: str, on_fault: FaultSink) -> None:
        self._device = device
        self._name = name
        self._on_fault = on_fault
        self._faulted = False

    def __getattr__(self, attr: str):
        value = getattr(self._device, attr)
        if attr not in ("read", "show", "beep", "capture"):
            return value

        def call(*args, **kwargs):
            try:
                if not is_available(self._device):
                    return self._fail(attr, "unavailable")
                result = value(*args, **kwargs)
            except Exception as exc:  # cualquier falla del equipo se degrada a «sin dato»
                return self._fail(attr, f"{type(exc).__name__}: {exc}")
            self._faulted = False
            return result

        return call

    def _fail(self, attr: str, reason: str):
        if not self._faulted:
            self._faulted = True
            code = "camera_fault" if self._name == "count_source" else "sensor_fault"
            self._on_fault(code, {"sensor": self._name, "error": reason[:200]})
        if attr == "read":
            return dict.fromkeys(variables_of(self._device))
        if attr == "capture":
            return CountSample(None, None, None, "error", "device_fault")
        return None


def guard_controllers(ctl, on_fault: FaultSink):
    """Copia de `Controllers` con sensor, pantalla, zumbador y conteo protegidos; el reloj y la salud no cambian."""
    return replace(
        ctl,
        sensor=Guarded(ctl.sensor, "environment_sensor", on_fault),
        display=Guarded(ctl.display, "display", on_fault),
        buzzer=Guarded(ctl.buzzer, "buzzer", on_fault),
        counter=Guarded(ctl.counter, "count_source", on_fault),
    )
