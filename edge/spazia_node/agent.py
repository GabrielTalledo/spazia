"""Agente del nodo (D-06, R29–R34, SD-05): muestrea, agrega por minuto, encola y publica con acuse; atiende órdenes
y el Shadow `config` (reglas en `commands.py` y `shadow.py`).

El mismo código corre en el nodo real y en el emulado; solo cambian los controladores. Toda espera pasa por
`ctl.clock.sleep` y la agenda se recalcula con `clock.now()` tras cada despertar (OC-01, X-05).
"""

from __future__ import annotations

import asyncio
import json
import uuid
from datetime import datetime, timedelta
from pathlib import Path

from . import __version__
from .aggregator import MinuteAggregator, ThresholdWatcher, rules_from_config
from .clock_schedule import ActiveSchedule, floor_minute, on_grid, seconds_to_next_multiple
from .commands import CommandRunner, default_handlers
from .config import NodeConfig
from .envelope import UuidV7Generator, build_message, check_message, minute_iso, utc_iso
from .hal import Controllers
from .hal.base import NO_COUNT_STATS, VARIABLES, is_available
from .hal.guard import guard_controllers
from .publisher import BUCKET_RATE, OutboxSender, Publisher, ReadingsBatcher, occupancy_level
from .queue import OutboxQueue
from .shadow import ShadowSync, shadow_topic

SAMPLES_PER_MINUTE = 6
MODEL = "people@1.0.0"
BACKFILL_AGE = timedelta(seconds=120)  # más de dos periodos de lectura: el envío es de reposición (03 L573)
MAX_GAP_MINUTES = 60
UNSYNCED_RETRY_S = 5.0
EXIT_STEPS = 20
DRAIN_STEP_S = 1 / BUCKET_RATE  # una ficha por paso: el vaciado sostiene el relleno del cubo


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
        zone_id: str | None = None,
    ) -> None:
        self.node_id = node_id
        self.ctl = ctl = guard_controllers(ctl, self.emit_event)  # una falla del equipo no tumba el agente
        self.queue = queue
        self.publisher = publisher
        if state_dir is not None:
            state_dir.mkdir(parents=True, exist_ok=True)
        self.state = "operational"  # o "degraded_clock" (Degradado: reloj)
        self.restart_requested = False
        self._outbox = OutboxSender(queue, publisher, ctl.clock, BACKFILL_AGE)
        self.shadow = ShadowSync(self, state_dir, self._outbox.bucket)
        self.config = self.shadow.restore(config)  # la configuración aplicada sobrevive al reinicio (R34)
        self.commands = CommandRunner(ctl.clock, self._ack_sink, default_handlers(self), state_dir)
        self._ids = UuidV7Generator()
        self._agg = MinuteAggregator(VARIABLES)
        self._notice: tuple[list[str], datetime] | None = None  # aviso del operador y hasta cuándo se muestra (FE-117)
        self._alarm_lines: list[str] | None = None  # alarma local vigente (FE-100); None = estado normal
        self._normal_lines: list[str] = []
        self._configure()
        self._batch = ReadingsBatcher(queue)
        # Zona del conteo: la del espacio real si se indica; el núcleo descarta conteos de zonas ajenas al espacio.
        self._zone_id = zone_id or str(uuid.uuid5(uuid.NAMESPACE_URL, f"zone:{node_id}"))
        self._seq = 0
        self._started = self.last_tick = ctl.clock.now()  # last_tick: progreso del bucle para el watchdog
        self._high_signalled = False
        self._cur_minute: datetime | None = None
        self._hb_slot: int | None = None
        self._last_level: int | None = None
        self._announced = self._unsynced_sent = False
        self._unsynced_msg: dict | None = None

    def _configure(self) -> None:
        """Fija reglas, horario y agenda con la configuración vigente (decisión 4: al aplicar la configuración)."""
        self._watcher = ThresholdWatcher(rules_from_config(self.config.offline_rules))
        self._schedule = ActiveSchedule(self.config.active, self.config.tz)
        self._next_sample_at: datetime | None = None
        self._alarm_lines = None  # reglas nuevas: la alarma anterior ya no aplica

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

    def _occupancy_entry(self) -> tuple[dict, str]:
        sample = self.ctl.counter.capture()
        entry = {
            "seq": self._seq,
            "zone_id": self._zone_id,
            "zone_version": 1,
            "ts": utc_iso(self.ctl.clock.now()),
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
        """Latido (D-06 L818, 02 §8.3): salud del equipo, cola, enlace, versiones y métricas del conteo si existe."""
        now, counter = self.ctl.clock.now(), self.ctl.counter
        camera = is_available(counter)
        return {
            "ts": utc_iso(now),
            "uptime_s": int((now - self._started).total_seconds()),
            **self.ctl.health.sample(),
            "queue_depth": depth,
            "queue_purged_total": self.queue.purged_unacked_total(),
            "agent_version": __version__,
            "model_version": MODEL if camera else None,
            **(stats() if camera and callable(stats := getattr(counter, "stats", None)) else NO_COUNT_STATS),
        }

    def _on_sample(self, sample: dict, now: datetime) -> None:
        self._agg.add(sample)
        for crossing in self._watcher.observe(sample, now):
            self._raise_alarm(crossing)
            crossing["reading_ts"] = utc_iso(crossing["reading_ts"])
            self.emit_event("threshold_crossed", crossing)
        if self._alarm_lines is not None and not self._watcher.active():
            self._alarm_lines = None  # la alerta se cerró en el nodo: vuelve a la página normal (F-02)
            self._refresh_display()

    def _raise_alarm(self, crossing: dict) -> None:
        """Alarma local por regla, también sin enlace (02 §8.3): página de alertas y zumbador según la configuración."""
        if self.config.local_display:
            self._alarm_lines = ["ALERTA", f"{crossing['variable']} {crossing['value']:g}"]
            self._refresh_display()
        if self.config.local_sound:
            self.ctl.buzzer.beep(3)

    def _refresh_display(self) -> None:
        """Prioridad de la pantalla: alarma local, luego aviso vigente y por último la página normal."""
        self.ctl.display.show(self._alarm_lines or (self._notice[0] if self._notice else self._normal_lines))

    def show_notice(self, lines: list[str], ttl_s: int) -> None:
        """Muestra un aviso del operador durante `ttl_s` segundos; después vuelve solo a la página normal (DLT-016)."""
        self._notice = (lines, self.ctl.clock.now() + timedelta(seconds=ttl_s))
        self._refresh_display()

    def clear_notice(self) -> None:
        """Orden `clear_display`: retira el aviso y la alarma mostrada; la regla vuelve a sonar solo si se rearma."""
        self._notice = self._alarm_lines = None
        self._refresh_display()

    def _expire_notice(self, now: datetime) -> None:
        if self._notice is not None and now >= self._notice[1]:
            self._notice = None
            self._refresh_display()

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

    async def handle_message(self, topic: str, payload: bytes) -> None:
        """Enrutador para `Link(on_message=...)`: órdenes, `get/accepted` y `update/delta` del Shadow."""
        if topic.endswith("/commands"):
            await self.handle_command(payload)
        elif topic == shadow_topic(self.node_id, "get/accepted"):
            await self.handle_shadow_get(json.loads(payload))
        elif topic == shadow_topic(self.node_id, "update/delta"):
            await self.handle_shadow_delta(json.loads(payload))

    async def handle_command(self, raw: bytes) -> None:
        await self.commands.handle(raw)

    async def _ack_sink(self, body: dict) -> None:
        """Encola el acuse como prioritario y lo envía ya si hay ficha; nunca espera dentro del manejador."""
        if self.ctl.clock.is_synchronized():
            topic, now = topic_for(self.config.env, self.node_id, "ack"), self.ctl.clock.now()
            self._outbox.enqueue_urgent(topic, self._build("ack", body, "on_demand"), now)
        await self._outbox.drain()

    async def pump(self) -> None:
        """Un paso de envío sin esperas: primero *Shadow* y acuses, luego datos; todo respeta el cubo (R27)."""
        if await self.shadow.sync(self._outbox):  # con el enlace caído no se gastan fichas en la cola
            await self._outbox.drain()

    async def handle_shadow_get(self, doc: dict) -> None:
        await self.shadow.on_document(doc, partial=False)

    async def handle_shadow_delta(self, doc: dict) -> None:
        await self.shadow.on_document(doc, partial=True)

    def reconfigure(self, config: NodeConfig) -> None:
        """Aplica una configuración nueva: reglas, horario y agenda se recalculan (decisión 4)."""
        self.config = config
        self._configure()

    async def run(self) -> None:
        """Bucle del agente hasta cancelarse o hasta un reinicio pedido por orden (systemd lo levanta de nuevo)."""
        clock = self.ctl.clock
        while not self.restart_requested:
            now = self.last_tick = clock.now()
            if not clock.is_synchronized():
                await self._degraded(now)
                await clock.sleep(UNSYNCED_RETRY_S)
            else:
                if self.state != "operational":
                    self._recover_clock()
                self._tick(now)
                await self.pump()
                await clock.sleep(self._next_delay())
            await asyncio.sleep(0)
        for _ in range(EXIT_STEPS):  # antes de salir, los acuses pendientes (el del reinicio) al ritmo del cubo
            await self.pump()
            if not self._outbox.urgent:
                break
            await clock.sleep(DRAIN_STEP_S)

    def _tick(self, now: datetime) -> None:
        minute = floor_minute(now)
        if not self._announced:
            self._announced = True
            for code, detail in [("node_started", {"agent": "spazia_node"}), *self.shadow.boot_events]:
                self.emit_event(code, detail)
        if self._cur_minute is None:
            self._cur_minute = minute
        if minute > self._cur_minute:
            self._seal_until(minute)
        self._expire_notice(now)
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
            self._batch.add(minute_iso(start + timedelta(minutes=index)), self._agg.close_minute())
        self._cur_minute = minute
        self._publish_cadence(minute)

    def _publish_cadence(self, boundary: datetime) -> None:
        cfg = self.config
        active = self._schedule.is_active(boundary)
        if self._batch.due(boundary, active, cfg.publish_every_s, cfg.idle_every_s):
            minutes = self._batch.peek()
            self._emit("readings", {"readings": minutes})
            self._batch.commit(minutes)
        if active and on_grid(boundary, cfg.vision_every_s) and is_available(self.ctl.counter):
            entry, reason = self._occupancy_entry()
            self._emit("occupancy", {"counts": [entry]}, reason)
        self._check_queue_high(self.queue.depth())
        self._normal_lines = [self.node_id, utc_iso(boundary)]
        self._refresh_display()
        self.queue.purge(self.ctl.clock.now())

    def _next_delay(self) -> float:
        now = self.ctl.clock.now()
        delay = (self._next_sample_at - now).total_seconds() if self._next_sample_at else 0.0
        if self._outbox.backlog or self.shadow.starved:
            delay = min(delay, DRAIN_STEP_S)
        return max(delay, 0.001)

    async def _degraded(self, now: datetime) -> None:
        """Sin hora válida: no se agrega ni se encola; solo se avisa `time_unsynced` al haber enlace."""
        if self.state != "degraded_clock":
            self.state = "degraded_clock"
            self._agg.reset()
            self._cur_minute = self._next_sample_at = None
            self.ctl.display.show(["Degradado: reloj"])
            body = {"code": "time_unsynced", "ts": utc_iso(now), "detail": {}}
            self._unsynced_msg = self._build("event", body, "on_change")
        if not self._unsynced_sent and self._unsynced_msg is not None:
            topic = topic_for(self.config.env, self.node_id, "event")
            self._unsynced_sent = await self.publisher.publish(topic, self._unsynced_msg)

    def _recover_clock(self) -> None:
        """Con hora válida de nuevo se reanuda el muestreo; los minutos sin hora no se reconstruyen."""
        self.state = "operational"
        self._unsynced_msg, self._unsynced_sent, self._hb_slot = None, False, None

    async def flush(self) -> int:
        """Publica en orden lo pendiente sin cubo; solo marca como enviado tras el acuse y para en el primer fallo."""
        return await self._outbox.flush()

    async def run_minute(self) -> None:
        """Un minuto del emulador por línea de comandos: muestrea, agrega, encola los cuatro tipos y publica."""
        clock = self.ctl.clock
        minute_start = floor_minute(clock.now())
        for _ in range(SAMPLES_PER_MINUTE):
            self._on_sample(self.ctl.sensor.read(), clock.now())
            await clock.sleep(60 / SAMPLES_PER_MINUTE)
        self._emit("readings", {"readings": [{"ts": minute_iso(minute_start), "values": self._agg.close_minute()}]})
        entry, reason = self._occupancy_entry()
        self._emit("occupancy", {"counts": [entry]}, reason)
        depth = self.queue.depth()
        self._emit("heartbeat", self._heartbeat_body(depth))
        self._check_queue_high(depth)
        self._normal_lines = [self.node_id, utc_iso(clock.now())]
        self._refresh_display()
        await self.flush()
        self.queue.purge(clock.now())
