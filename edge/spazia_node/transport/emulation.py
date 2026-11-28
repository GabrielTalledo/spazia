"""Publicadores del emulador (SD-05, 02 §8.4): fallas de transporte, reposición histórica y límite de tasa.

Envuelven a un `Publisher` sin tocar al agente: la cola local, el acuse y el reenvío siguen siendo los reales.
Solo los carga el emulador; el agente del nodo real no los usa.
"""

from __future__ import annotations

import asyncio
import time
from collections.abc import Awaitable, Callable
from datetime import UTC, datetime

from ..envelope import UuidV7Generator, utc_iso
from ..publisher import Publisher

BACKFILL_MAX_RATE = 4.0  # mensajes por segundo y nodo: 20 % bajo el límite de 5 (DLT-028) [SUPUESTO]
_HISTORIC_KINDS = ("readings", "occupancy")


def kind_of(topic: str) -> str:
    return topic.rsplit("/", 1)[1]


class FaultyPublisher(Publisher):
    """Fallas de transporte: `disconnect` retiene (sin acuse, la cola conserva el orden), `duplicates` repite el
    mensaje con el mismo `msg_id` y `burst` publica copias con `msg_id` nuevo sin pasar por el cubo de fichas (INV-15).
    """

    def __init__(self, inner: Publisher, clock_now: Callable[[], datetime] | None = None) -> None:
        self.inner = inner
        self.disconnected = False
        self.duplicating = False
        self.on_link_change: Callable[[bool], None] | None = None
        self._ids = UuidV7Generator()
        self.clock_now = clock_now or (lambda: datetime.now(UTC))
        self._last: tuple[str, dict] | None = None

    def set_disconnected(self, value: bool) -> None:
        if value != self.disconnected:
            self.disconnected = value
            if self.on_link_change:
                self.on_link_change(not value)

    async def publish(self, topic: str, payload: dict) -> bool:
        if self.disconnected:
            return False
        ok = await self.inner.publish(topic, payload)
        if ok and self.duplicating:
            await self.inner.publish(topic, payload)
        if ok and "msg_id" in payload:  # `burst` solo copia mensajes con sobre, no el Shadow ni la validación
            self._last = (topic, payload)
        return ok

    async def burst(self, count: int) -> int:
        """Publica `count` copias válidas del último mensaje, cada una con `msg_id` nuevo; devuelve las enviadas."""
        if self._last is None or self.disconnected:
            return 0
        topic, payload = self._last
        sent = 0
        for _ in range(count):
            now = self.clock_now()
            copy = {**payload, "msg_id": self._ids.next(now), "sent_at": utc_iso(now)}
            if not await self.inner.publish(topic, copy):
                break
            sent += 1
        return sent


class BackfillPublisher(Publisher):
    """Marca como `backfill` lecturas y conteos que se reenvían como historia (03 L573)."""

    def __init__(self, inner: Publisher) -> None:
        self.inner = inner

    async def publish(self, topic: str, payload: dict) -> bool:
        if kind_of(topic) in _HISTORIC_KINDS and payload.get("reason") != "backfill":
            payload = {**payload, "reason": "backfill"}
        return await self.inner.publish(topic, payload)


class RatePublisher(Publisher):
    """Limita la tasa sostenida de un nodo (`rate` mensajes por segundo) con reloj y espera inyectables."""

    def __init__(
        self,
        inner: Publisher,
        rate: float = BACKFILL_MAX_RATE,
        monotonic: Callable[[], float] = time.monotonic,
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
    ) -> None:
        if rate <= 0:
            raise ValueError("la tasa debe ser positiva")
        self.inner = inner
        self._gap = 1.0 / rate
        self._monotonic = monotonic
        self._sleep = sleep
        self._next_at = 0.0

    async def publish(self, topic: str, payload: dict) -> bool:
        now = self._monotonic()
        if now < self._next_at:
            await self._sleep(self._next_at - now)
            now = self._next_at
        self._next_at = now + self._gap
        return await self.inner.publish(topic, payload)


class ShadowRouter(Publisher):
    """Con `--mqtt`: el *Shadow* (`$aws/things/...`) va al *broker* local; los datos, al sumidero de siempre."""

    def __init__(self, data: Publisher, link: Publisher) -> None:
        self.data = data
        self.link = link

    async def publish(self, topic: str, payload: dict) -> bool:
        target = self.link if topic.startswith("$aws/things/") else self.data
        return await target.publish(topic, payload)
