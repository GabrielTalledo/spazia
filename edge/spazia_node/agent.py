"""Agente del nodo (D-06, R29–R31, SD-05): muestrea, agrega por minuto, encola y publica con acuse.

El mismo código corre en el nodo real y en el emulado; solo cambian los controladores. Toda espera pasa por
`ctl.clock.sleep` y la agenda se recalcula con `clock.now()` tras cada despertar (OC-01, X-05).
"""

from __future__ import annotations

import asyncio
import uuid
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path

from . import __version__
from .aggregator import MinuteAggregator, ThresholdWatcher, rules_from_config
from .clock_schedule import ActiveSchedule, floor_minute, on_grid, seconds_to_next_multiple
from .config import NodeConfig
from .envelope import UuidV7Generator, build_message, check_message, minute_iso, utc_iso
from .hal.base import VARIABLES, Buzzer, Clock, CountSource, Display, EnvironmentSensor
from .publisher import Publisher, ReadingsBatcher, TokenBucket, occupancy_level
from .queue import OutboxQueue

SAMPLES_PER_MINUTE = 6
MODEL = "people@1.0.0"
BACKFILL_AGE = timedelta(seconds=120)  # más de dos periodos de lectura: el envío es de reposición (03 L573)
MAX_GAP_MINUTES = 60
UNSYNCED_RETRY_S = 5.0
DRAIN_STEP_S = 1.0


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
        self,
        node_id: str,
        config: NodeConfig,
        ctl: Controllers,
        queue: OutboxQueue,
        publisher: Publisher,
        *,
        state_dir: Path | None = None,
    ) -> None:
        self.node_id = node_id
        self.config = config
        self.ctl = ctl
        self.queue = queue
        self.publisher = publisher
        self.state_dir = state_dir
        if state_dir is not None:
            state_dir.mkdir(parents=True, exist_ok=True)
        self.state = "operational"  # o "degraded_clock" (Degradado: reloj)
        self._ids = UuidV7Generator()
        self._agg = MinuteAggregator(VARIABLES)
        self._watcher = ThresholdWatcher(rules_from_config(config.offline_rules))
        self._schedule = ActiveSchedule(config.active, config.tz)
        self._batch = ReadingsBatcher(queue)
        self._bucket = TokenBucket(ctl.clock)
        self._zone_id = str(uuid.uuid5(uuid.NAMESPACE_URL, f"zone:{node_id}"))
        self._seq = 0
        self._started = ctl.clock.now()
        self._high_signalled = False
        self._backlog = False
        self._cur_minute: datetime | None = None
        self._next_sample_at: datetime | None = None
        self._hb_slot: int | None = None
        self._last_level: int | None = None
        self._announced = False
        self._unsynced_msg: dict | None = None
        self._unsynced_sent = False

    # -- construcción y encolado -------------------------------------------------------------------------------

    def _build(self, kind: str, body: dict, reason: str) -> dict:
        message = build_message(self._ids, self.ctl.clock.now(), self.config.config_version, reason, body)
        check_message(kind, message)
        return message

    def _emit(self, kind: str, body: dict, reason: str = "periodic") -> None:
        """Valida y encola; sin hora válida no se encola nada (SD-05)."""
        if not self.ctl.clock.is_synchronized():
            return
        message = self._build(kind, body, reason)
        self.queue.enqueue(topic_for(self.config.env, self.node_id, kind), message, self.ctl.clock.now())

    def emit_event(self, code: str, detail: dict) -> None:
        self._emit("event", {"code": code, "ts": utc_iso(self.ctl.clock.now()), "detail": detail}, "on_change")

    def _readings_body(self, minute_start: datetime, values: dict) -> dict:
        return {"readings": [{"ts": minute_iso(minute_start), "values": values}]}

    def _occupancy_entry(self) -> tuple[dict, str]:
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
        level = occupancy_level(sample.count, self.config.occupancy_levels)
        changed = level is not None and self._last_level is not None and level != self._last_level
        if level is not None:
            self._last_level = level
        return entry, "on_change" if changed and self.config.on_change else "periodic"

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
            "queue_purged_total": self.queue.purged_unacked_total(),
            "link_type": "wifi",
            "rssi_dbm": -60,
            "agent_version": __version__,
            "model_version": MODEL,
            "inference_p95_ms": 150.0,
            "valid_capture_ratio": 1.0,
        }

    def _on_sample(self, sample: dict, now: datetime) -> None:
        self._agg.add(sample)
        for crossing in self._watcher.observe(sample, now):
            crossing["reading_ts"] = utc_iso(crossing["reading_ts"])
            self.emit_event("threshold_crossed", crossing)

    def _check_queue_high(self, depth: int) -> None:
        """Emite queue_high una sola vez al cruzar el umbral y rearma al bajar (D-06)."""
        high = depth >= self.config.queue_high
        if high and not self._high_signalled:
            purged = self.queue.purged_unacked_total()
            self.emit_event(
                "queue_high", {"depth": depth, "threshold": self.config.queue_high, "purged_expired": purged}
            )
            self.ctl.buzzer.beep()
        self._high_signalled = high

    # -- bucle de operación ------------------------------------------------------------------------------------

    async def run(self) -> None:
        """Bucle del agente hasta cancelarse: reloj válido, muestreo, sellado en el borde del minuto y publicación."""
        clock = self.ctl.clock
        while True:
            now = clock.now()
            if not clock.is_synchronized():
                await self._degraded(now)
                await clock.sleep(UNSYNCED_RETRY_S)
            else:
                if self.state != "operational":
                    self._recover_clock()
                self._tick(now)
                await self._drain()
                await clock.sleep(self._next_delay())
            await asyncio.sleep(0)

    def _tick(self, now: datetime) -> None:
        minute = floor_minute(now)
        if not self._announced:
            self._announced = True
            self.emit_event("node_started", {"agent": "spazia_node"})
        if self._cur_minute is None:
            self._cur_minute = minute
        if minute > self._cur_minute:
            self._seal_until(minute)
        slot = int(now.timestamp() // self.config.heartbeat_every_s)
        if slot != self._hb_slot:
            self._hb_slot = slot
            self._emit("heartbeat", self._heartbeat_body(self.queue.depth()))
        if self._next_sample_at is None or now >= self._next_sample_at:
            self._on_sample(self.ctl.sensor.read(), now)
            self._next_sample_at = now + timedelta(seconds=seconds_to_next_multiple(now, self.config.read_every_s))

    def _seal_until(self, minute: datetime) -> None:
        """Sella los minutos cerrados hasta `minute` (exclusivo) y aplica la cadencia en ese borde."""
        start = self._cur_minute
        gap = int((minute - start).total_seconds() // 60)
        if gap > MAX_GAP_MINUTES:  # salto de reloj: solo el minuto con muestras
            start, gap = minute - timedelta(minutes=1), 1
        for index in range(gap):
            moment = start + timedelta(minutes=index)
            self._batch.add(minute_iso(moment), self._agg.close_minute())
        self._cur_minute = minute
        self._publish_cadence(minute)

    def _publish_cadence(self, boundary: datetime) -> None:
        cfg = self.config
        active = self._schedule.is_active(boundary)
        if self._batch.due(boundary, active, cfg.publish_every_s, cfg.idle_every_s):
            minutes = self._batch.peek()
            self._emit("readings", {"readings": minutes})
            self._batch.commit(minutes)
        if active and on_grid(boundary, cfg.vision_every_s):
            entry, reason = self._occupancy_entry()
            self._emit("occupancy", {"counts": [entry]}, reason)
        self._check_queue_high(self.queue.depth())
        self.ctl.display.show([self.node_id, utc_iso(boundary)])
        self.queue.purge(self.ctl.clock.now())

    def _next_delay(self) -> float:
        now = self.ctl.clock.now()
        delay = (self._next_sample_at - now).total_seconds() if self._next_sample_at else 0.0
        if self._backlog:
            delay = min(delay, DRAIN_STEP_S)
        return max(delay, 0.001)

    # -- reloj no sincronizado (SD-05) -------------------------------------------------------------------------

    async def _degraded(self, now: datetime) -> None:
        """Sin hora válida: no se agrega ni se encola; solo se avisa `time_unsynced` al haber enlace."""
        if self.state != "degraded_clock":
            self.state = "degraded_clock"
            self._agg.reset()
            self._cur_minute = None
            self._next_sample_at = None
            self.ctl.display.show(["Degradado: reloj"])
            self._unsynced_msg = self._build(
                "event", {"code": "time_unsynced", "ts": utc_iso(now), "detail": {}}, "on_change"
            )
        if not self._unsynced_sent and self._unsynced_msg is not None:
            topic = topic_for(self.config.env, self.node_id, "event")
            self._unsynced_sent = await self.publisher.publish(topic, self._unsynced_msg)

    def _recover_clock(self) -> None:
        """Con hora válida de nuevo se reanuda el muestreo; los minutos sin hora no se reconstruyen."""
        self.state = "operational"
        self._unsynced_msg = None
        self._unsynced_sent = False
        self._hb_slot = None

    # -- publicación -------------------------------------------------------------------------------------------

    async def _send(self, row: tuple[int, str, dict, datetime, int]) -> bool:
        message_id, topic, payload, created, attempts = row
        kind = topic.rsplit("/", 1)[1]
        late = attempts > 0 or self.ctl.clock.now() - created > BACKFILL_AGE
        if kind in ("readings", "occupancy") and late and payload.get("reason") != "backfill":
            payload = {**payload, "reason": "backfill"}
        if await self.publisher.publish(topic, payload):
            self.queue.ack(message_id)
            return True
        self.queue.mark_failed(message_id)
        return False

    async def _drain(self) -> int:
        """Publica en orden lo pendiente con el cubo de fichas; se detiene si falta ficha o cae el enlace."""
        sent = 0
        self._backlog = False
        while rows := self.queue.pending_rows(10):
            for row in rows:
                if not self._bucket.try_take():
                    self._backlog = True
                    return sent
                if not await self._send(row):
                    return sent
                sent += 1
        return sent

    async def flush(self) -> int:
        """Publica en orden lo pendiente sin cubo; solo marca como enviado tras el acuse y para en el primer fallo."""
        sent = 0
        while rows := self.queue.pending_rows(100):
            for row in rows:
                if not await self._send(row):
                    return sent
                sent += 1
        return sent

    async def run_minute(self) -> None:
        """Un minuto del emulador por línea de comandos: muestrea, agrega, encola los cuatro tipos y publica."""
        clock = self.ctl.clock
        minute_start = floor_minute(clock.now())
        for _ in range(SAMPLES_PER_MINUTE):
            self._on_sample(self.ctl.sensor.read(), clock.now())
            await clock.sleep(60 / SAMPLES_PER_MINUTE)
        self._emit("readings", self._readings_body(minute_start, self._agg.close_minute()))
        entry, reason = self._occupancy_entry()
        self._emit("occupancy", {"counts": [entry]}, reason)
        depth = self.queue.depth()
        self._emit("heartbeat", self._heartbeat_body(depth))
        self._check_queue_high(depth)
        self.ctl.display.show([self.node_id, utc_iso(clock.now())])
        await self.flush()
        self.queue.purge(clock.now())
