"""Diagnósticos de la sesión de mantenimiento (FE-62, ADR-0025, SPEC-030 §2.3 y R10-R11, INV-06, INV-07).

Siete lecturas cerradas del propio agente que vuelven en `ack.result` (diagnostic-result v1, ≤ 8 KiB, enmascarado). No
hay consola, subprocesos, túneles ni puertos de entrada: los parámetros solo eligen entre valores enumerados. La
sesión la comprueba `commands.py`; los ejecutores se registran en `dispatch.py`, igual en el nodo real y el emulado.
El búfer de registros y el enmascarado están en `maintenance_logs.py`.
"""

from __future__ import annotations

import asyncio
import json
import logging
import math
import os
import time
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from pathlib import Path

from .commands import CommandError, Handler
from .envelope import utc_iso
from .hal.base import is_available, variables_of
from .hal.real import SystemClock
from .maintenance_logs import MASK, LogSource, default_log_source, mask, mask_messages, tail_entries
from .telemetry import SystemHealth
from .transport.base import ConnectParams

__all__ = ["MASK", "Diagnostics", "LogSource", "default_log_source", "maintenance_handlers", "mask", "mask_messages"]

MAX_RESULT_BYTES = 8192
PROBES = 3
PROBE_TIMEOUT_S = 2.0
DAY = timedelta(hours=24)
UPTIME_FILE = Path("/proc/uptime")
SYNC_STAMP = Path("/run/systemd/timesync/synchronized")  # systemd-timesyncd lo toca en cada sincronización

log = logging.getLogger("spazia_node.maintenance")


def _fit(result: dict) -> dict:
    """Descarta las líneas más antiguas hasta 8 KiB, medidos con espacios como `jsonb::text` en la base del núcleo."""
    lines = result["data"].get("lines")
    while lines and len(json.dumps(result, ensure_ascii=False).encode("utf-8")) > MAX_RESULT_BYTES:
        del lines[0]
        result["truncated"] = True
    return result


def _within(value: object, low: float, high: float) -> float | None:
    return value if isinstance(value, (int, float)) and low <= value <= high else None


def _record_start(path: Path | None, now: datetime) -> list[datetime]:
    """Reinicios del agente en 24 h: todo arranque con un registro previo cuenta como reinicio."""
    if path is None:
        return []
    restarts: list[datetime] = []
    try:
        if path.exists():
            stored = [datetime.fromisoformat(s) for s in json.loads(path.read_text(encoding="utf-8"))]
            restarts = [t for t in [*stored, now] if now - t < DAY]
        path.write_text(json.dumps([t.isoformat() for t in restarts]), encoding="utf-8")
    except (OSError, ValueError, TypeError) as error:
        log.warning("No se pudo llevar la cuenta de reinicios: %s", type(error).__name__)
    return restarts


class Diagnostics:
    """Los siete ejecutores sobre un agente; solo leen su estado y sus controladores (D-06)."""

    def __init__(self, agent) -> None:
        self.agent = agent
        self.last_sent_ok_at: datetime | None = None
        state = agent.shadow.state.path
        self._restarts = _record_start(state.parent / "agent_restarts.json" if state else None, agent.ctl.clock.now())
        agent.on_outbox_sent(self._sent)

    def _sent(self, topic: str) -> None:
        """Anota el último envío de datos con acuse del broker (los acuses de órdenes no cuentan)."""
        if not topic.endswith("/ack"):
            self.last_sent_ok_at = self.agent.ctl.clock.now()

    def _agent_uptime(self) -> int:
        return max(int((self.agent.ctl.clock.now() - self.agent._started).total_seconds()), 0)

    def _device_uptime(self) -> int:
        """Tiempo encendido del equipo; en un nodo emulado, el del agente."""
        if isinstance(self.agent.ctl.health, SystemHealth):
            try:
                return int(float(UPTIME_FILE.read_text(encoding="utf-8").split()[0]))
            except (OSError, ValueError, IndexError):
                pass
        return self._agent_uptime()

    async def system_status(self, _params: dict) -> dict:
        body = self.agent._heartbeat_body(self.agent.queue.depth())
        real = isinstance(self.agent.ctl.health, SystemHealth) and hasattr(os, "getloadavg")
        return {
            "uptime_s": self._device_uptime(),
            "load_1m": round(os.getloadavg()[0], 2) if real else None,
            "memory_used_pct": _within(body["mem_pct"] or None, 0, 100),  # 0.0 = el sistema no lo ofrece
            "disk_used_pct": _within(body["disk_pct"], 0, 100),
            "cpu_temp_c": _within(body["soc_temp_c"] or None, -40, 125),
            "agent_version": body["agent_version"],
            "model_version": body["model_version"],
        }

    def _link(self) -> object:
        """Enlace al broker; en el emulador con broker local va detrás de `ShadowRouter`."""
        return getattr(self.agent.publisher, "link", self.agent.publisher)

    def _link_cut(self) -> bool | None:
        """Corte de enlace inyectado por el emulador; None si el publicador no lo simula."""
        publisher = self.agent.publisher
        return getattr(getattr(publisher, "data", publisher), "disconnected", None)

    def _broker_state(self) -> str:
        cut, connected = self._link_cut(), getattr(self._link(), "connected", None)
        if cut or connected is False:
            return "inactive"
        return "active" if connected or cut is False else "unknown"

    async def service_status(self, params: dict) -> dict:
        """Estado visto desde el proceso; lo que no se mide va nulo y los reinicios sin registro, en 0 [SUPUESTO]."""
        service, now = params["service"], self.agent.ctl.clock.now()
        state, since = "active", None
        if service == "agent":
            since = self._agent_uptime()
        elif service == "node":
            since = self._device_uptime()
        elif service == "broker_client":
            state = self._broker_state()
        elif not self.agent.ctl.clock.is_synchronized():
            state = "inactive"
        own = service in ("agent", "broker_client")  # ambos viven en el proceso del agente
        restarts = sum(1 for t in self._restarts if now - t < DAY) if own else 0
        return {"service": service, "state": state, "since_s": since, "restarts_24h": restarts}

    async def _probe(self) -> float | None:
        """Milisegundos de un sondeo saliente al broker; nulo sin respuesta o si el transporte no lo ofrece."""
        link = self._link()
        transport = getattr(link, "transport", None)
        if transport is None or self._link_cut():
            return None
        params = ConnectParams(link.host, link.port, None, link.thing_name)
        start = time.perf_counter()
        try:
            reached = await asyncio.wait_for(transport.reachable(params), PROBE_TIMEOUT_S)
        except Exception:
            return None
        return round((time.perf_counter() - start) * 1000, 1) if reached is True else None

    async def network(self, _params: dict) -> dict:
        health = self.agent.ctl.health.sample()
        link, signal = health.get("link_type"), _within(health.get("rssi_dbm"), -120, 0)
        return {
            "link_type": link if link in ("wifi", "ethernet", "cellular") else "unknown",
            "signal_dbm": None if link == "ethernet" or signal is None else round(signal),
            "broker_latency_ms": [await self._probe() for _ in range(PROBES)],
            "bytes_last_hour": None,  # el agente aún no cuenta bytes enviados
        }

    async def queue_status(self, _params: dict) -> dict:
        queue = self.agent.queue
        rows = [row for row in queue.pending_rows(queue.depth() or 1) if not row[1].endswith("/ack")]
        return {
            "queued": len(rows),
            "oldest_at": utc_iso(rows[0][3]) if rows else None,
            "last_sent_ok_at": utc_iso(self.last_sent_ok_at) if self.last_sent_ok_at else None,
        }

    async def tail_logs(self, params: dict) -> tuple[dict, bool]:
        service, level, count = params["service"], params["level"], params["lines"]
        lines, cut = tail_entries(self.agent.log_source(service, count, level), level, count)
        return {"service": service, "level": level, "lines": lines}, cut

    async def sensor_read(self, params: dict) -> dict:
        """Lectura instantánea que no entra en la agregación; la cámara no es una variable (INV-07)."""
        variable, sensor = params["variable"], self.agent.ctl.sensor
        if variable not in variables_of(sensor):
            raise CommandError("invalid_command", "La variable no es ambiental o este nodo no la mide")
        operational = is_available(sensor)
        value = sensor.read().get(variable) if operational else None
        if not (isinstance(value, (int, float)) and math.isfinite(value)):
            value = None
        quality = "unavailable" if not operational else "fault" if value is None else "ok"
        read_at = utc_iso(self.agent.ctl.clock.now())
        return {"variable": variable, "value": value, "quality": quality, "read_at": read_at}

    async def clock(self, _params: dict) -> dict:
        synced_at = None
        if isinstance(self.agent.ctl.clock, SystemClock):
            try:
                synced_at = utc_iso(datetime.fromtimestamp(SYNC_STAMP.stat().st_mtime, UTC))
            except OSError:
                pass
        source = "ntp" if self.agent.ctl.clock.is_synchronized() else "none"  # [SUPUESTO] no distingue el RTC
        return {"offset_ms": None, "source": source, "last_sync_at": synced_at}

    def _bound(self, kind: str, collect: Callable) -> Handler:
        async def handler(params: dict) -> dict:
            try:
                data = await collect(params)
            except CommandError:
                raise
            except Exception as error:  # el detalle del fallo puede llevar secretos: solo sale el tipo, al registro
                log.warning("Diagnóstico %s sin completar: %s", kind, type(error).__name__)
                raise CommandError("execution_error", "No se pudo completar el diagnóstico") from None
            data, cut = data if isinstance(data, tuple) else (data, False)
            collected = utc_iso(self.agent.ctl.clock.now())
            return _fit({"type": kind, "collected_at": collected, "truncated": cut, "data": data})

        return handler

    def handlers(self) -> dict[str, Handler]:
        collectors = {
            "diag_system_status": self.system_status,
            "diag_service_status": self.service_status,
            "diag_network": self.network,
            "diag_queue_status": self.queue_status,
            "diag_tail_logs": self.tail_logs,
            "diag_sensor_read": self.sensor_read,
            "diag_clock": self.clock,
        }
        return {kind: self._bound(kind, collect) for kind, collect in collectors.items()}


def maintenance_handlers(agent) -> dict[str, Handler]:
    """Ejecutores de diagnóstico; el origen de registros es `agent.log_source` (por omisión, `default_log_source`)."""
    return Diagnostics(agent).handlers()
