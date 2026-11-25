"""Publicación del nodo (R31, DLT-034): interfaz con acuse, cubo de fichas y agrupación de lecturas por cadencia.

`FilePublisher` escribe JSONL (emulador por línea de comandos); en operación el publicador es `transport.Link`.
"""

from __future__ import annotations

import json
from abc import ABC, abstractmethod
from datetime import datetime
from pathlib import Path

from .clock_schedule import on_grid
from .hal.base import Clock
from .queue import OutboxQueue

BUCKET_CAPACITY = 10  # [SUPUESTO hasta medir en PV-01]; el pico queda por debajo de los 5 msg/s de R27
BUCKET_RATE = 4.0


class Publisher(ABC):
    @abstractmethod
    async def publish(self, topic: str, payload: dict) -> bool:
        """Publica y devuelve True solo si hubo acuse; False si el enlace está caído."""


class FilePublisher(Publisher):
    """Escribe una línea `{"topic", "payload"}` por mensaje; el acuse es la escritura completa."""

    def __init__(self, path: Path) -> None:
        self.path = path
        path.parent.mkdir(parents=True, exist_ok=True)

    async def publish(self, topic: str, payload: dict) -> bool:
        line = json.dumps({"topic": topic, "payload": payload}, ensure_ascii=False)
        with self.path.open("a", encoding="utf-8") as handle:
            handle.write(line + "\n")
        return True


class TokenBucket:
    """Cubo de fichas de las publicaciones (03 L576, INV-15): capacidad 10 y relleno de 4 fichas por segundo."""

    def __init__(self, clock: Clock, capacity: int = BUCKET_CAPACITY, rate: float = BUCKET_RATE) -> None:
        self._clock = clock
        self.capacity = capacity
        self.rate = rate
        self._tokens = float(capacity)
        self._stamp = clock.now()

    def try_take(self) -> bool:
        now = self._clock.now()
        elapsed = max((now - self._stamp).total_seconds(), 0.0)
        self._stamp = now
        self._tokens = min(float(self.capacity), self._tokens + elapsed * self.rate)
        if self._tokens >= 1.0:
            self._tokens -= 1.0
            return True
        return False


class ReadingsBatcher:
    """Reúne los minutos cerrados y decide cuándo publicarlos: cada `every_s` en horario activo y cada `idle_every_s`
    fuera de él, siempre en la rejilla del reloj; fuera de horario van todos en un solo mensaje `periodic`.
    """

    def __init__(self, store: OutboxQueue | None = None) -> None:
        self._store = store
        self._minutes: list[dict] = store.saved_minutes() if store else []

    def add(self, minute_ts: str, values: dict) -> None:
        self._minutes.append({"ts": minute_ts, "values": values})
        if self._store:
            self._store.save_minute(minute_ts, values)

    def due(self, boundary: datetime, active: bool, every_s: int, idle_every_s: int) -> bool:
        return bool(self._minutes) and on_grid(boundary, every_s if active else idle_every_s)

    def peek(self) -> list[dict]:
        return self._minutes[:1440]

    def commit(self, taken: list[dict]) -> None:
        """Da por encolados los minutos tomados; se llama tras encolar (mejor repetir que perder)."""
        self._minutes = self._minutes[len(taken) :]
        if self._store:
            self._store.drop_minutes([m["ts"] for m in taken])

    def take(self) -> list[dict]:
        taken = self.peek()
        self.commit(taken)
        return taken

    def __len__(self) -> int:
        return len(self._minutes)


def occupancy_level(count: int | None, levels: tuple[int, int]) -> int | None:
    """Nivel de ocupación 0, 1 o 2 según los límites; None si no hay dato (no cuenta como cambio)."""
    if count is None:
        return None
    return sum(count >= limit for limit in levels)
