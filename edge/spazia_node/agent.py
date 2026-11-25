"""Agente del nodo (D-06, R15–R17): muestrea, agrega por minuto, guarda en la cola y publica con acuse.

El mismo código corre en el nodo real y en el emulado; solo cambian los controladores.
"""

from __future__ import annotations

import uuid
from dataclasses import dataclass

from . import __version__
from .aggregator import MinuteAggregator
from .config import NodeConfig
from .envelope import UuidV7Generator, build_message, minute_iso, utc_iso
from .hal.base import VARIABLES, Buzzer, Clock, CountSource, Display, EnvironmentSensor
from .publisher import Publisher
from .queue import OutboxQueue

SAMPLES_PER_MINUTE = 6
MODEL = "people@1.0.0"


@dataclass
class Controllers:
    clock: Clock
    sensor: EnvironmentSensor
    display: Display
    buzzer: Buzzer
    counter: CountSource


def topic_for(env: str, node_id: str, kind: str) -> str:
    """El node_id y el tipo viajan solo en el tópico (INV-06)."""
    return f"$aws/rules/tesis_spazia_{env}_ingest/v1/{node_id}/{kind}"


class Agent:
    def __init__(
        self, node_id: str, config: NodeConfig, ctl: Controllers, queue: OutboxQueue, publisher: Publisher
    ) -> None:
        self.node_id = node_id
        self.config = config
        self.ctl = ctl
        self.queue = queue
        self.publisher = publisher
        self._ids = UuidV7Generator()
        self._agg = MinuteAggregator(VARIABLES)
        self._zone_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f"zone:{node_id}"))
        self._seq = 0
        self._started = ctl.clock.now()
        self._high_signalled = False

    def _emit(self, kind: str, body: dict, reason: str = "periodic") -> None:
        now = self.ctl.clock.now()
        message = build_message(self._ids, now, self.config.config_version, reason, body)
        self.queue.enqueue(topic_for(self.config.env, self.node_id, kind), message, now)

    def emit_event(self, code: str, detail: dict) -> None:
        self._emit("event", {"code": code, "ts": utc_iso(self.ctl.clock.now()), "detail": detail}, "on_change")

    def _readings_body(self, minute_start, values: dict) -> dict:
        return {"readings": [{"ts": minute_iso(minute_start), "values": values}]}

    def _occupancy_body(self) -> dict:
        now = self.ctl.clock.now()
        sample = self.ctl.counter.capture()
        entry = {
            "seq": self._seq,
            "zone_id": self._zone_id,
            "zone_version": 1,
            "ts": utc_iso(now),
            "count": sample.count,
            "count_low": sample.low,
            "count_high": sample.high,
            "quality": sample.quality,
            "skip_reason": sample.skip_reason,
            "age_s": 0,
            "model_version": MODEL,
        }
        self._seq += 1
        return {"counts": [entry]}

    def _heartbeat_body(self, depth: int) -> dict:
        now = self.ctl.clock.now()
        return {
            "ts": utc_iso(now),
            "uptime_s": int((now - self._started).total_seconds()),
            "cpu_pct": 20.0,
            "mem_pct": 35.0,
            "disk_pct": 12.0,
            "soc_temp_c": 48.0,
            "throttled": False,
            "queue_depth": depth,
            "link_type": "wifi",
            "rssi_dbm": -60,
            "agent_version": __version__,
            "model_version": MODEL,
            "inference_p95_ms": 150.0,
            "valid_capture_ratio": 1.0,
        }

    async def run_minute(self) -> None:
        """Un minuto de trabajo: muestrea, agrega, encola los cuatro tipos y publica lo pendiente."""
        clock = self.ctl.clock
        minute_start = clock.now().replace(second=0, microsecond=0)
        for _ in range(SAMPLES_PER_MINUTE):
            self._agg.add(self.ctl.sensor.read())
            await clock.sleep(60 / SAMPLES_PER_MINUTE)
        self._emit("readings", self._readings_body(minute_start, self._agg.close_minute()))
        self._emit("occupancy", self._occupancy_body())
        depth = self.queue.depth()
        self._emit("heartbeat", self._heartbeat_body(depth))
        self._check_queue_high(depth)
        self.ctl.display.show([self.node_id, utc_iso(clock.now())])
        await self.flush()
        self.queue.purge(clock.now())

    def _check_queue_high(self, depth: int) -> None:
        """Emite queue_high una sola vez al cruzar el umbral y rearma al bajar (D-06)."""
        high = depth >= self.config.queue_high
        if high and not self._high_signalled:
            self.emit_event("queue_high", {"depth": depth, "threshold": self.config.queue_high})
            self.ctl.buzzer.beep()
        self._high_signalled = high

    async def flush(self) -> int:
        """Publica en orden lo pendiente; solo marca como enviado tras el acuse y se detiene en el primer fallo."""
        sent = 0
        while batch := self.queue.pending():
            for message_id, topic, payload in batch:
                if not await self.publisher.publish(topic, payload):
                    return sent
                self.queue.ack(message_id)
                sent += 1
        return sent
