"""Órdenes al nodo (R32, INV-08, D-07 L918, DLT-016): a lo sumo una vez, nunca después de `expires_at`, en serie.

Los `command_id` atendidos se guardan 7 días en SQLite (`state_dir/commands.sqlite`): una orden repetida devuelve el
acuse guardado sin ejecutarse; una vencida se descarta con `expired`; una exclusiva con otra en curso falla con `busy`.
Durante una actualización solo se aceptan órdenes de pantalla (D-07); las demás fallan con `busy`.
"""

from __future__ import annotations

import asyncio
import json
import re
import sqlite3
from collections.abc import Awaitable, Callable
from datetime import datetime, timedelta
from pathlib import Path

from .hal.base import Clock

RETENTION = timedelta(days=7)
FINAL = ("succeeded", "failed", "expired")
EXCLUSIVE = {"restart_service", "flush_queue", "capture_snapshot", "capture_config_image", "run_validation_capture"}
SCREEN = {"display_message", "clear_display"}  # las únicas admitidas durante una actualización (D-07)
UPDATING = "Hay una actualización en curso"
# Parámetros obligatorios por tipo (contracts/schemas/command.v1); los tipos sin entrada no llevan parámetros.
REQUIRED_PARAMS = {
    "display_message": ("text", "severity", "ttl_s"),
    "play_sound": ("pattern", "repetitions"),
    "capture_snapshot": ("max_width_px",),
    "capture_config_image": ("max_width_px",),
    "run_validation_capture": (),
    "restart_service": ("service",),
    "update_config": ("version",),
    "clear_display": (),
    "sync_time": (),
    "flush_queue": (),
    "set_mode": ("mode",),
}
MODES = ("normal", "event", "maintenance")
_NO_PARAMS = {"clear_display", "sync_time", "flush_queue"}
_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

Handler = Callable[[dict], Awaitable[str | None]]
AckSink = Callable[[dict], Awaitable[None]]


class CommandError(Exception):
    """Falla controlada de una orden: `code` breve en inglés y `detail` en español para el operador."""

    def __init__(self, code: str, detail: str | None = None) -> None:
        super().__init__(detail or code)
        self.code = code
        self.detail = detail


def _parse_ts(value: object) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        return None


def check_command(cmd: dict) -> str | None:
    """Motivo del rechazo de una orden mal formada, o None si cumple lo esencial de command.v1."""
    if cmd.get("v") != 1 or cmd.get("type") not in REQUIRED_PARAMS:
        return "versión o tipo de orden desconocidos"
    attempt, params = cmd.get("attempt"), cmd.get("params")
    if not isinstance(attempt, int) or isinstance(attempt, bool) or not 1 <= attempt <= 4:
        return "attempt fuera de rango"
    if not isinstance(params, dict):
        return "params debe ser un objeto"
    stamps = (_parse_ts(cmd.get("issued_at")), _parse_ts(cmd.get("expires_at")))
    if any(ts is None or ts.tzinfo is None for ts in stamps):  # sin zona no se puede comparar con la hora UTC
        return "issued_at o expires_at no son fechas válidas con zona horaria"
    missing = [name for name in REQUIRED_PARAMS[cmd["type"]] if name not in params]
    if missing or (cmd["type"] in _NO_PARAMS and params):
        return f"parámetros inválidos para {cmd['type']}"
    if cmd["type"] == "set_mode" and (set(params) != {"mode"} or params["mode"] not in MODES):
        return "parámetros inválidos para set_mode"
    return None


class CommandLog:
    """Registro de órdenes atendidas con su último acuse; sobrevive al reinicio del agente."""

    def __init__(self, path: str) -> None:
        self._db = sqlite3.connect(path, isolation_level=None)
        self._db.execute("PRAGMA journal_mode=WAL")
        self._db.execute("PRAGMA synchronous=NORMAL")
        self._db.execute(
            "CREATE TABLE IF NOT EXISTS command_log (command_id TEXT PRIMARY KEY, state TEXT NOT NULL, "
            "code TEXT, detail TEXT, handled_at TEXT NOT NULL, executions INTEGER NOT NULL DEFAULT 0)"
        )
        # Una orden que quedó a medias por un reinicio no se repite (INV-08): se cierra como fallida.
        self._db.execute(
            "UPDATE command_log SET state = 'failed', code = 'interrupted', "
            "detail = 'El agente se reinició durante la ejecución' WHERE state NOT IN ('succeeded','failed','expired')"
        )

    def get(self, command_id: str) -> tuple[str, str | None, str | None] | None:
        row = self._db.execute(
            "SELECT state, code, detail FROM command_log WHERE command_id = ?", (command_id,)
        ).fetchone()
        return (row[0], row[1], row[2]) if row else None

    def put(self, command_id: str, state: str, code: str | None, detail: str | None, now: datetime) -> None:
        self._db.execute(
            "INSERT INTO command_log(command_id, state, code, detail, handled_at) VALUES (?, ?, ?, ?, ?) "
            "ON CONFLICT(command_id) DO UPDATE SET state = excluded.state, code = excluded.code, "
            "detail = excluded.detail",
            (command_id, state, code, detail, now.isoformat()),
        )
        if state == "executing":
            self._db.execute("UPDATE command_log SET executions = executions + 1 WHERE command_id = ?", (command_id,))

    def executions(self, command_id: str) -> int:
        row = self._db.execute("SELECT executions FROM command_log WHERE command_id = ?", (command_id,)).fetchone()
        return int(row[0]) if row else 0

    def purge(self, now: datetime) -> int:
        return self._db.execute(
            "DELETE FROM command_log WHERE handled_at < ?", ((now - RETENTION).isoformat(),)
        ).rowcount

    def close(self) -> None:
        self._db.close()


class CommandRunner:
    """Atiende órdenes una por una; los acuses salen por `ack_sink` (el agente los encola y publica)."""

    def __init__(self, clock: Clock, ack_sink: AckSink, handlers: dict[str, Handler], state_dir: Path | None):
        self.clock = clock
        self.ack_sink = ack_sink
        self.handlers = handlers
        self.log = CommandLog(str(state_dir / "commands.sqlite") if state_dir is not None else ":memory:")
        self._serial = asyncio.Lock()
        self._exclusive_running = False
        self.updating: Callable[[], bool] = lambda: False  # lo fija el despliegue firmado (SPEC-023)

    def _blocked(self, cmd: dict) -> bool:
        return cmd["type"] not in SCREEN and self.updating()

    async def _ack(self, cmd: dict, state: str, code: str | None = None, detail: str | None = None) -> None:
        self.log.put(cmd["command_id"], state, code, detail, self.clock.now())
        await self._send(cmd, state, code, detail)

    async def _send(self, cmd: dict, state: str, code: str | None, detail: str | None) -> None:
        attempt = cmd.get("attempt") if isinstance(cmd.get("attempt"), int) else 1
        body = {
            "command_id": cmd["command_id"],
            "attempt": min(max(attempt, 1), 4),
            "state": state,
            "code": code,
            "detail": detail[:280] if detail else None,
        }
        await self.ack_sink(body)

    def _expired(self, cmd: dict) -> bool:
        return self.clock.now() > _parse_ts(cmd["expires_at"])

    async def handle(self, raw: bytes) -> None:
        """Sin hora válida no se decide la vigencia: la orden se ignora y el núcleo la reenvía o la vence (SD-05)."""
        if not self.clock.is_synchronized():
            return
        try:
            cmd = json.loads(raw)
        except (ValueError, UnicodeDecodeError):
            return
        if not isinstance(cmd, dict) or not _UUID.match(str(cmd.get("command_id", ""))):
            return
        self.log.purge(self.clock.now())
        stored = self.log.get(cmd["command_id"])
        if stored is not None:  # repetida: acuse guardado, sin ejecutar (INV-08)
            await self._send(cmd, *stored)
            return
        if error := check_command(cmd):
            await self._ack(cmd, "failed", "invalid_command", error)
        elif self._expired(cmd):
            await self._ack(cmd, "expired", "expired_on_arrival")
        elif self._blocked(cmd):
            await self._ack(cmd, "failed", "busy", UPDATING)
        elif cmd["type"] in EXCLUSIVE and self._exclusive_running:
            await self._ack(cmd, "failed", "busy", "Hay otra orden exclusiva en curso")
        else:
            await self._ack(cmd, "received")
            await self._execute(cmd)

    async def _execute(self, cmd: dict) -> None:
        exclusive = cmd["type"] in EXCLUSIVE
        if exclusive:
            self._exclusive_running = True
        try:
            async with self._serial:
                if self._expired(cmd):  # venció mientras esperaba turno: nunca tras expires_at
                    await self._ack(cmd, "expired", "expired_before_execution")
                    return
                if self._blocked(cmd):  # la actualización empezó mientras esperaba turno
                    await self._ack(cmd, "failed", "busy", UPDATING)
                    return
                await self._ack(cmd, "executing")
                state, code, detail = await self._run_handler(cmd)
                await self._ack(cmd, state, code, detail)
        finally:
            if exclusive:
                self._exclusive_running = False

    async def _run_handler(self, cmd: dict) -> tuple[str, str | None, str | None]:
        handler = self.handlers.get(cmd["type"])
        if handler is None:
            return "failed", "unsupported", "Este nodo no admite la orden"
        try:
            return "succeeded", None, await handler(cmd["params"])
        except CommandError as error:
            return "failed", error.code, error.detail
        except Exception as error:  # una falla del controlador no tumba al agente
            return "failed", "execution_error", str(error)[:280]

    def close(self) -> None:
        self.log.close()


def default_handlers(agent) -> dict[str, Handler]:
    """Manejadores del agente; la captura de imágenes no existe en operación (INV-07, vista instantánea en F3)."""
    ctl = agent.ctl

    async def display_message(params: dict) -> str | None:
        agent.show_notice([params["text"]], int(params["ttl_s"]))  # con vigencia: vuelve solo a la página normal
        return None

    async def play_sound(params: dict) -> str | None:
        ctl.buzzer.beep(int(params["repetitions"]))
        return None

    async def clear_display(_params: dict) -> str | None:
        agent.clear_notice()
        return None

    async def sync_time(_params: dict) -> str | None:
        return "Hora sincronizada"  # sin hora válida la orden ni se admite (CommandRunner.handle)

    async def flush_queue(_params: dict) -> str | None:
        await agent.pump()
        return "Envío de la cola iniciado; sale al ritmo del cubo de fichas"

    async def update_config(params: dict) -> str | None:
        if params["version"] <= agent.config.config_version:
            return "La versión pedida ya está aplicada"
        if not await agent.shadow.request():
            raise CommandError("link_down", "No se pudo pedir la configuración")
        return "Configuración pedida"

    async def restart_service(params: dict) -> str | None:
        if params["service"] != "agent":
            raise CommandError("unsupported", "Este nodo no tiene ese servicio")
        agent.restart_requested = True
        return "Reinicio programado"

    async def set_mode(params: dict) -> str | None:
        """SPEC-027 R14-R15: el modo y su perfil viajan por el Shadow `config`; la orden solo adelanta su lectura."""
        if agent.config.mode == params["mode"]:
            return "El modo pedido ya está aplicado"
        if not await agent.shadow.request():
            raise CommandError("link_down", "No se pudo pedir la configuración")
        return "Modo pedido; se aplica con el perfil de la configuración"

    async def no_capture(_params: dict) -> str | None:
        raise CommandError("unsupported", "La captura no está disponible en este nodo")

    return {
        "display_message": display_message,
        "play_sound": play_sound,
        "clear_display": clear_display,
        "sync_time": sync_time,
        "flush_queue": flush_queue,
        "update_config": update_config,
        "restart_service": restart_service,
        "set_mode": set_mode,
        "capture_snapshot": no_capture,
        "capture_config_image": no_capture,
        "run_validation_capture": no_capture,
    }
