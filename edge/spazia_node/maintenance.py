"""Diagnósticos de la sesión de mantenimiento (FE-62, ADR-0025, SPEC-030 §2.3 y R10-R11, INV-06, INV-07).

Siete lecturas cerradas del propio agente que vuelven en `ack.result` (diagnostic-result v1, ≤ 8 KiB, enmascarado). No
hay consola, subprocesos, túneles ni puertos de entrada: los parámetros solo eligen entre valores enumerados. La
sesión la comprueba `commands.py`; los ejecutores se registran en `dispatch.py`, igual en el nodo real y el emulado.
"""

from __future__ import annotations

import asyncio
import json
import logging
import math
import os
import re
import time
from collections import deque
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from pathlib import Path

from .commands import CommandError, Handler
from .envelope import utc_iso
from .hal.base import is_available, variables_of
from .hal.real import SystemClock
from .telemetry import SystemHealth
from .transport.base import ConnectParams

MAX_RESULT_BYTES = 8192
MAX_MESSAGE = 240
BUFFER_LINES = 500
PROBES = 3
PROBE_TIMEOUT_S = 2.0
DAY = timedelta(hours=24)
MASK = "[oculto]"
RANK = {"warning": 1, "error": 2, "critical": 3}
ALIASES = {"warn": "warning", "err": "error", "fatal": "critical"}
# Registros de cada nombre lógico de servicio [SUPUESTO]; «node» y «agent» ven todos los del proceso.
SERVICE_LOGGERS = {"broker_client": ("spazia_node.transport", "spazia_node.retry"), "time_sync": ("spazia_node.clock",)}
UPTIME_FILE = Path("/proc/uptime")
SYNC_STAMP = Path("/run/systemd/timesync/synchronized")  # systemd-timesyncd lo toca en cada sincronización

LogSource = Callable[[str, int, str], list[dict]]  # (service, lines, level) -> [{ts, level, message}]
log = logging.getLogger("spazia_node.maintenance")

_KEY = r"[A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?-----"
_KEY_BEGIN = re.compile(f"-----BEGIN {_KEY}")
_KEY_END = re.compile(f"-----END {_KEY}")
_KEY_BLOCK = re.compile(f"-----BEGIN {_KEY}.*?-----END {_KEY}", re.S)
_KEY_OPEN = re.compile(f"-----BEGIN {_KEY}.*", re.S)  # bloque sin cierre: se oculta hasta el final
_KEY_CLOSE = re.compile(rf"\A.*-----END {_KEY}", re.S)  # bloque sin encabezado: se oculta desde el principio
_KEY_TAIL = re.compile(r"^\s*[A-Za-z0-9+/=]{4,}\s*$")  # cuerpo de una clave cuyo encabezado quedó fuera
_CONTROL = re.compile(r"[\x00-\x08\x0b-\x1f\x7f]")
_PATTERNS = tuple(
    (re.compile(pattern), replacement)
    for pattern, replacement in (
        (
            r"(?i)(authorization[\"']?\s*[:=]\s*[\"']?(?:(?:bearer|basic|token|digest|apikey|aws4-hmac-sha256)"
            r"[ \t]+)?)[^\n]+",
            rf"\g<1>{MASK}",
        ),
        (r"(?i)\b(bearer[ \t]+)[A-Za-z0-9._~+/=-]{8,}", rf"\g<1>{MASK}"),
        (
            r"(?i)((?:password|passwd|pwd|contraseña|secret|token|api[_-]?key|access[_-]?key)[\"']?[ \t]*[=:][ \t]*)"
            r"(?:\"(?:\\.|[^\"\\\n])*\"?|'(?:\\.|[^'\\\n])*'?|\S+)",
            rf"\g<1>{MASK}",
        ),
        (r"(?<![A-Z0-9])(?:AKIA|ASIA)[A-Z0-9]{12,}", MASK),
        (r"eyJ[\w-]{8,}\.[\w-]{8,}\.[\w-]+", MASK),
        (r"(://[^/\s:@]*:)[^/\s@]+(?=@)", rf"\g<1>{MASK}"),
        (
            r"(?<![\d.])(?:10(?:\.\d{1,3}){3}|(?:192\.168|169\.254|172\.(?:1[6-9]|2\d|3[01]))(?:\.\d{1,3}){2})"
            r"(?!\d|\.\d)",
            MASK,
        ),
        (r"(?i)(?<![0-9a-f])(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}(?![0-9a-f])", MASK),
        (r"(?i)(?<![\w:])(?:fe80|f[cd][0-9a-f]{2}):[0-9a-f:]*[0-9a-f](?:%\w+)?", MASK),
        (r"(?m)^[ \t]*[A-Za-z0-9+/]{40,}={0,2}[ \t]*$", MASK),
    )
)


def mask(text: str) -> str:
    """Oculta secretos y direcciones de red internas de un texto (R11)."""
    for block in (_KEY_BLOCK, _KEY_OPEN, _KEY_CLOSE):
        text = block.sub(MASK, text)
    for pattern, replacement in _PATTERNS:
        text = pattern.sub(replacement, text)
    return text


def mask_messages(messages: list[str]) -> list[str]:
    """Como `mask`, siguiendo un bloque de clave privada repartido en varias líneas de registro."""
    masked: list[str] = []
    inside = False
    for text in messages:
        if inside:
            if (end := _KEY_END.search(text)) is None:
                masked.append(MASK)
                continue
            text, inside = MASK + text[end.end() :], False
        text = _KEY_BLOCK.sub(MASK, text)
        if begin := _KEY_BEGIN.search(text):
            text, inside = text[: begin.start()] + MASK, True
        elif end := _KEY_END.search(text):
            for back in range(len(masked) - 1, -1, -1):
                if not _KEY_TAIL.match(messages[back]):
                    break
                masked[back] = MASK
            text = MASK + text[end.end() :]
        masked.append(mask(text))
    return masked


class _LogBuffer(logging.Handler):
    """Últimos avisos y errores del agente en memoria: origen por omisión, sin `journalctl` ni archivos."""

    def __init__(self) -> None:
        super().__init__(logging.WARNING)
        self.records: deque[tuple[str, dict]] = deque(maxlen=BUFFER_LINES)

    def emit(self, record: logging.LogRecord) -> None:
        try:
            message = record.getMessage()
            if record.exc_info and record.exc_info[1] is not None:
                message += f" ({type(record.exc_info[1]).__name__}: {record.exc_info[1]})"
            level = "critical" if record.levelno >= logging.CRITICAL else "warning"
            if logging.ERROR <= record.levelno < logging.CRITICAL:
                level = "error"
            entry = {"ts": datetime.fromtimestamp(record.created, UTC), "level": level, "message": message}
            self.records.append((record.name, entry))
        except Exception:
            self.handleError(record)
        if not logging.getLogger().handlers and logging.lastResort:  # sin configuración, sigue saliendo por stderr
            logging.lastResort.handle(record)

    def snapshot(self) -> list[tuple[str, dict]]:
        with self.lock:
            return list(self.records)


_BUFFER = _LogBuffer()
logging.getLogger("spazia_node").addHandler(_BUFFER)


def default_log_source(service: str, lines: int, level: str) -> list[dict]:
    """Origen por omisión; enmascara antes de filtrar por nivel para no perder el inicio de un bloque repartido."""
    prefixes = SERVICE_LOGGERS.get(service, ("spazia_node",))
    entries = [entry for name, entry in _BUFFER.snapshot() if name.startswith(prefixes)]
    safe = mask_messages([entry["message"] for entry in entries])
    found = [
        {**entry, "message": message}
        for entry, message in zip(entries, safe, strict=True)
        if RANK[entry["level"]] >= RANK[level]
    ]
    return found[-lines:]


def _tail(raw: list[dict], level: str, lines: int) -> tuple[list[dict], bool]:
    """Ordena, enmascara (antes de filtrar o recortar), deja el nivel pedido y las `lines` más recientes."""
    entries = []
    for item in raw:
        ts = item["ts"] if item["ts"].tzinfo else item["ts"].replace(tzinfo=UTC)
        text = str(item["message"]).encode("utf-8", "replace").decode("utf-8")
        name = str(item["level"]).lower()
        entries.append((ts, ALIASES.get(name, name), _CONTROL.sub(" ", text)))
    entries.sort(key=lambda entry: entry[0])
    messages = mask_messages([entry[2] for entry in entries])
    wanted = [
        (ts, name, message)
        for (ts, name, _), message in zip(entries, messages, strict=True)
        if RANK.get(name, 0) >= RANK[level]
    ][-lines:]
    out = [{"ts": utc_iso(ts), "level": name, "message": message[:MAX_MESSAGE]} for ts, name, message in wanted]
    return out, any(len(message) > MAX_MESSAGE for _, _, message in wanted)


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
        self._watch_sends()

    def _watch_sends(self) -> None:
        """Anota el último envío de datos con acuse del broker (los acuses de órdenes no cuentan)."""
        sender = self.agent._outbox
        send = sender.send

        async def watched(row: tuple) -> bool:
            sent = await send(row)
            if sent and not row[1].endswith("/ack"):
                self.last_sent_ok_at = self.agent.ctl.clock.now()
            return sent

        sender.send = watched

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
        lines, cut = _tail(self.agent.log_source(service, count, level), level, count)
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
    """Fija el origen de registros del agente (asignable después) y devuelve los ejecutores de diagnóstico."""
    agent.log_source = default_log_source
    return Diagnostics(agent).handlers()
