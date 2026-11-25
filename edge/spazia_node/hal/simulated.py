"""Controladores simulados (D-06): mismos contratos que los reales, con reloj acelerado y fallas deterministas."""

from __future__ import annotations

import asyncio
import random
from datetime import UTC, datetime, timedelta

from .base import VARIABLES, Buzzer, Clock, CountSample, CountSource, Display, EnvironmentSensor

BASE = {"temperature": 24.0, "relative_humidity": 60.0, "uv_index": 5.0}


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

    def __init__(self, clock: Clock, seed: int = 0, dropouts: dict[str, set[int]] | None = None) -> None:
        self._clock = clock
        self._rng = random.Random(seed)
        self._start = clock.now().replace(second=0, microsecond=0)
        self.dropouts = dropouts or {}

    def read(self) -> dict[str, float | None]:
        minute = int((self._clock.now() - self._start).total_seconds() // 60)
        sample: dict[str, float | None] = {}
        for name in VARIABLES:
            if minute in self.dropouts.get(name, set()):
                sample[name] = None
            else:
                sample[name] = round(BASE[name] + self._rng.uniform(-1.0, 1.0), 2)
        return sample


class SimulatedDisplay(Display):
    def __init__(self) -> None:
        self.lines: list[str] = []

    def show(self, lines: list[str]) -> None:
        self.lines = list(lines)


class SimulatedBuzzer(Buzzer):
    def __init__(self) -> None:
        self.beeps = 0

    def beep(self, times: int = 1) -> None:
        self.beeps += times


class SimulatedCountSource(CountSource):
    """Conteo simulado; en las capturas de `skipped_at` (índices) no hay dato y la calidad es «skipped»."""

    def __init__(self, seed: int = 0, skipped_at: set[int] | None = None, inference_ms: float = 150.0) -> None:
        self._rng = random.Random(seed)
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
        self._valid += 1
        return CountSample(count, max(count - 2, 0), count + 2, "ok")

    def stats(self) -> dict[str, float | None]:
        ratio = round(self._valid / self._calls, 3) if self._calls else None
        return {"inference_p95_ms": self.inference_ms, "valid_capture_ratio": ratio}
