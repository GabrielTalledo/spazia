"""Controladores simulados (D-06): mismos contratos que los reales, con reloj acelerado y fallas deterministas."""

from __future__ import annotations

import asyncio
import math
import random
from collections.abc import Callable
from datetime import UTC, datetime, timedelta, timezone

from .base import VARIABLES, Buzzer, Clock, CountSample, CountSource, Display, EnvironmentSensor
from .oled_font import HEIGHT, WIDTH, render

BASE = {"temperature": 24.0, "relative_humidity": 60.0, "uv_index": 5.0}
LOCAL = timezone(timedelta(hours=-5))  # hora de Perú, sin horario de verano


def daylight(now: datetime) -> float:
    """Fracción del índice UV a esa hora: 0 de noche y 1 al mediodía (sale a las 6 y se pone a las 18) [SUPUESTO]."""
    local = now.astimezone(LOCAL)
    return max(0.0, math.sin(math.pi * (local.hour + local.minute / 60 - 6) / 12))


class SimulatedClock(Clock):
    """Reloj controlado: `sleep` avanza el tiempo simulado sin esperar."""

    def __init__(self, start: datetime) -> None:
        self._now = start.astimezone(UTC)
        self.synchronized = True

    def now(self) -> datetime:
        return self._now

    async def sleep(self, seconds: float) -> None:
        self._now += timedelta(seconds=seconds)
        await asyncio.sleep(0)  # cede el control sin esperar tiempo real

    def is_synchronized(self) -> bool:
        return self.synchronized


class SimulatedEnvironmentSensor(EnvironmentSensor):
    """Valores suaves con ruido; en los minutos de `dropouts` una variable no entrega muestras (devuelve None)."""

    def __init__(
        self,
        clock: Clock,
        seed: int = 0,
        dropouts: dict[str, set[int]] | None = None,
        offsets: Callable[[], dict[str, float]] | None = None,
        day_cycle: bool = False,  # el índice UV sigue la hora local (cero de noche)
    ) -> None:
        self._day_cycle = day_cycle
        self._clock = clock
        self._offsets = offsets  # desplazamiento por variable del escenario activo (SD-05)
        self._rng = random.Random(seed)
        self._start = clock.now().replace(second=0, microsecond=0)
        self.dropouts = dropouts or {}

    def read(self) -> dict[str, float | None]:
        minute = int((self._clock.now() - self._start).total_seconds() // 60)
        sample: dict[str, float | None] = {}
        shift = self._offsets() if self._offsets else {}
        for name in VARIABLES:
            if minute in self.dropouts.get(name, set()):
                sample[name] = None
            else:
                value = BASE[name] + shift.get(name, 0.0) + self._rng.uniform(-1.0, 1.0)
                if name == "uv_index" and self._day_cycle:
                    value = max(0.0, value) * daylight(self._clock.now())
                sample[name] = round(value, 2)
        return sample


class SimulatedDisplay(Display):
    """Pantalla simulada con réplica del OLED de 128 x 64 (02 §8.4): `frame` es el búfer que dibuja la interfaz."""

    width = WIDTH
    height = HEIGHT

    def __init__(self) -> None:
        self.lines: list[str] = []
        self.style: str | None = None  # tipo del aviso vigente (CAMBIO-017); la interfaz del emulador lo dibuja
        self.frame: bytes = render([])

    def show(self, lines: list[str], style: str | None = None) -> None:
        self.lines = list(lines)
        self.style = style
        self.frame = render(self.lines)


class SimulatedBuzzer(Buzzer):
    def __init__(self) -> None:
        self.beeps = 0

    def beep(self, times: int = 1) -> None:
        self.beeps += times


class SimulatedCountSource(CountSource):
    """Conteo simulado; en las capturas de `skipped_at` (índices) no hay dato y la calidad es «skipped»."""

    def __init__(
        self,
        seed: int = 0,
        skipped_at: set[int] | None = None,
        inference_ms: float = 150.0,
        scale: Callable[[], float] | None = None,
    ) -> None:
        self._scale = scale  # multiplicador de afluencia del escenario activo
        self._rng = random.Random(seed)
        self._scores = random.Random(seed + 7919)  # aparte: la serie de conteos no cambia al agregar la confianza
        self._calls = 0
        self._valid = 0
        self.skipped_at = skipped_at or set()
        self.inference_ms = inference_ms

    def capture(self) -> CountSample:
        index = self._calls
        self._calls += 1
        if index in self.skipped_at:
            return CountSample(None, None, None, "skipped", "camera_unavailable")
        count = self._rng.randint(5, 40)
        if self._scale:
            count = round(count * self._scale())
        self._valid += 1
        score = round(self._scores.uniform(0.55, 0.95), 3)  # [SUPUESTO] rango típico de un detector de personas
        return CountSample(count, max(count - 2, 0), count + 2, "ok", None, score if count else None)

    def stats(self) -> dict[str, float | None]:
        ratio = round(self._valid / self._calls, 3) if self._calls else None
        return {"inference_p95_ms": self.inference_ms, "valid_capture_ratio": ratio}
