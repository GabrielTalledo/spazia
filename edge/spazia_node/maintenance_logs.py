"""Registros del diagnóstico `diag_tail_logs` (FE-62, SPEC-030 R11, ADR-0025): búfer en memoria y enmascarado.

Los últimos avisos y errores del agente quedan en memoria (sin `journalctl` ni archivos) y todo texto se enmascara antes
de filtrar o recortar, para que ni secretos ni direcciones internas salgan en `ack.result`.
"""

from __future__ import annotations

import logging
import re
from collections import deque
from collections.abc import Callable
from datetime import UTC, datetime

from .envelope import utc_iso

MAX_MESSAGE = 240
BUFFER_LINES = 500
MASK = "[oculto]"
RANK = {"warning": 1, "error": 2, "critical": 3}
ALIASES = {"warn": "warning", "err": "error", "fatal": "critical"}
# Registros de cada nombre lógico de servicio [SUPUESTO]; «node» y «agent» ven todos los del proceso.
SERVICE_LOGGERS = {"broker_client": ("spazia_node.transport", "spazia_node.retry"), "time_sync": ("spazia_node.clock",)}

LogSource = Callable[[str, int, str], list[dict]]  # (service, lines, level) -> [{ts, level, message}]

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


def tail_entries(raw: list[dict], level: str, lines: int) -> tuple[list[dict], bool]:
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
