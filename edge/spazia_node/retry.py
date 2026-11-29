"""Reintento de publicaciones de control rechazadas por el broker (R30, X-09): espera exponencial con tope y
fluctuación completa, sin bucle caliente; el rechazo se registra en una línea JSON sin cuerpo ni credenciales.

Un PUBACK de rechazo (p. ej. 135, «no autorizado») no es una caída del enlace: no debe frenar latido ni telemetría.
"""

from __future__ import annotations

import json
import logging
import random
from datetime import UTC, datetime, timedelta

log = logging.getLogger("spazia_node")

BASE_S = 2.0
CAP_S = 300.0  # un rechazo por política no se arregla solo: un intento cada ≤ 5 min basta y no satura el broker


def rejection_of(publisher) -> int | None:
    """Código del PUBACK de rechazo de la última publicación fallida; None si falló por enlace o no se sabe."""
    code = getattr(publisher, "last_rejection", None)
    return code if isinstance(code, int) else None


class Backoff:
    """Ventana de reintento: tras cada rechazo espera `BASE_S`..`min(CAP_S, BASE_S·2^n)` con fluctuación completa."""

    def __init__(self, clock=None, rng: random.Random | None = None, base_s: float = BASE_S, cap_s: float = CAP_S):
        self._now = clock.now if clock is not None else (lambda: datetime.now(UTC))
        self._rng = rng or random.Random()
        self.base_s, self.cap_s = base_s, cap_s
        self.failures = 0
        self._until: datetime | None = None

    def ready(self) -> bool:
        return self._until is None or self._now() >= self._until

    def reject(self, topic: str, code: int) -> float:
        """Aplaza el siguiente intento y deja el registro estructurado del rechazo; devuelve la espera elegida."""
        self.failures += 1
        cap = min(self.cap_s, self.base_s * 2 ** min(self.failures, 16))
        delay = self.base_s + self._rng.random() * (cap - self.base_s)
        self._until = self._now() + timedelta(seconds=delay)
        record = {"event": "control_publish_rejected", "topic": topic, "reason_code": code}
        log.warning(json.dumps(record | {"attempt": self.failures, "retry_in_s": round(delay, 1)}))
        return delay

    def reset(self) -> None:
        self.failures, self._until = 0, None
