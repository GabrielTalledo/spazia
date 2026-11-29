"""Publicación del nodo (R31, DLT-034): interfaz con acuse, cubo de fichas y agrupación de lecturas por cadencia.

`FilePublisher` escribe JSONL (emulador por línea de comandos); en operación el publicador es `transport.Link`.
"""

from __future__ import annotations

import asyncio
import json
from abc import ABC, abstractmethod
from collections import deque
from collections.abc import Awaitable, Callable
from datetime import datetime, timedelta
from pathlib import Path

from .clock_schedule import on_grid
from .hal.base import Clock
from .queue import OutboxQueue
from .retry import rejection_of

BUCKET_CAPACITY = 1  # capacidad + relleno por segundo ≤ 5: el pico nunca supera el umbral de R27 (decisión 4)
BUCKET_RATE = 4.0  # [SUPUESTO hasta medir en PV-01]


class Publisher(ABC):
    last_rejection: int | None = None  # código del PUBACK si la última publicación la rechazó el broker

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
    """Cubo de fichas de las publicaciones (03 L576, INV-15): capacidad 1 y relleno de 4 fichas por segundo."""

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


class OutboxSender:
    """Vaciado de la cola local (R29, INV-01): en orden, solo marca enviado tras el acuse, un vaciado a la vez.

    `drain` respeta el cubo de fichas (operación); `flush` no (emulador por línea de comandos y orden `flush_queue`).
    El reenvío de lecturas y conteos atrasados se marca `reason = backfill` (03 L573).
    """

    def __init__(self, queue: OutboxQueue, publisher: Publisher, clock: Clock, backfill_age: timedelta) -> None:
        self.queue = queue
        self.publisher = publisher
        self.clock = clock
        self.backfill_age = backfill_age
        self.bucket = TokenBucket(clock)
        self.backlog = False
        self.link_lost = False  # alguna publicación falló: el Shadow se vuelve a sincronizar al reconectar
        self.urgent: deque[tuple[int, str, dict, datetime, int]] = deque()  # acuses: salen antes que los datos
        self._lock = asyncio.Lock()
        self._data_led = False  # el último paso empezó por la cola de datos (turnos con el control)
        self._on_sent: list[Callable[[str], None]] = []

    def add_sent_listener(self, listener: Callable[[str], None]) -> None:
        """Gancho público: `listener(topic)` se llama tras cada publicación con acuse del broker (FE-62)."""
        self._on_sent.append(listener)

    async def step(self, control: Callable[[OutboxSender], Awaitable[bool]]) -> None:
        """Paso de envío: primero el control (*Shadow*), luego la cola; si en el paso anterior la cola quedó sin ficha,
        alternan turnos para que el tráfico de control nunca la deje sin vaciar (EV-103)."""
        self._data_led = lead = self.backlog and not self._data_led
        if lead:
            await self.drain()
        if await control(self) and not lead:  # con el enlace caído no se gastan fichas en la cola
            await self.drain()

    async def send(self, row: tuple[int, str, dict, datetime, int]) -> bool:
        message_id, topic, payload, created, attempts = row
        kind = topic.rsplit("/", 1)[1]
        late = attempts > 0 or self.clock.now() - created > self.backfill_age
        if kind in ("readings", "occupancy") and late and payload.get("reason") != "backfill":
            payload = {**payload, "reason": "backfill"}
        if await self.publisher.publish(topic, payload):
            self.queue.ack(message_id)
            if any(item[0] == message_id for item in self.urgent):  # un acuse confirmado no se vuelve a enviar
                self.urgent = deque(item for item in self.urgent if item[0] != message_id)
            for listener in self._on_sent:
                listener(topic)
            return True
        self.queue.mark_failed(message_id)
        if rejection_of(self.publisher) is None:  # un rechazo del broker no es corte: no se resincroniza el Shadow
            self.link_lost = True
        return False

    def enqueue_urgent(self, topic: str, payload: dict, now: datetime) -> None:
        """Persiste el mensaje (sobrevive al reinicio) y lo marca prioritario para el próximo envío."""
        message_id = self.queue.enqueue(topic, payload, now)
        self.urgent.append((message_id, topic, payload, now, 0))

    async def drain(self) -> int:
        """Se detiene si falta ficha (deja `backlog`) o cae el enlace; si otro vaciado está en curso, no hace nada."""
        if self._lock.locked():
            return 0
        async with self._lock:
            sent, self.backlog = 0, False
            while self.urgent:
                if not self.bucket.try_take():
                    self.backlog = True
                    return sent
                if not await self.send(self.urgent[0]):
                    self.urgent.clear()  # siguen en la cola persistente y salen en orden al reconectar
                    return sent
                sent += 1  # `send` ya lo quitó de `urgent`
            while rows := self.queue.pending_rows(10):
                for row in rows:
                    if not self.bucket.try_take():
                        self.backlog = True
                        return sent
                    if not await self.send(row):
                        return sent
                    sent += 1
            return sent

    async def flush(self) -> int:
        async with self._lock:
            sent = 0
            while rows := self.queue.pending_rows(100):
                for row in rows:
                    if not await self.send(row):
                        return sent
                    sent += 1
            return sent
