"""Servidor de la interfaz del emulador (02 §8.4, LOTE-F1-08 decisiones 1 y 2): aiohttp con token de un solo arranque.

Escucha en 127.0.0.1 salvo `--bind`; sin el token (cabecera `X-Emulator-Token` o `?token=`) toda ruta responde 401.
"""

from __future__ import annotations

import asyncio
import contextlib
import json
import secrets
from collections.abc import Awaitable, Callable
from pathlib import Path

from aiohttp import WSMsgType, web

from ..fleet import FleetSettings
from .control import ControlError, FleetController

STATIC = Path(__file__).parent / "static"
FRAME_PERIOD_S = 0.4
CONTROL = web.AppKey("control", FleetController)
TOKEN = web.AppKey("token", str)
CLIENTS = web.AppKey("clients", set)


def _error(status: int, detail: str) -> web.Response:
    return web.json_response({"detail": detail}, status=status)


@web.middleware
async def require_token(request: web.Request, handler: Callable[[web.Request], Awaitable[web.StreamResponse]]):
    given = request.headers.get("X-Emulator-Token") or request.query.get("token") or ""
    if not secrets.compare_digest(given.encode(), request.app[TOKEN].encode()):
        return _error(401, "Falta el acceso a la interfaz del emulador; use el enlace que imprime el arranque.")
    return await handler(request)


async def _json(request: web.Request) -> dict:
    try:
        body = await request.json()
    except (ValueError, UnicodeDecodeError):
        raise ControlError("el cuerpo debe ser un documento JSON") from None
    if not isinstance(body, dict):
        raise ControlError("el cuerpo debe ser un objeto JSON")
    return body


def _guarded(action: Callable[[web.Request], Awaitable[web.Response]]):
    async def handler(request: web.Request) -> web.Response:
        try:
            return await action(request)
        except ControlError as exc:
            return _error(422, str(exc))

    return handler


async def index(request: web.Request) -> web.Response:
    page = (STATIC / "index.html").read_text(encoding="utf-8").replace("{{token}}", request.app[TOKEN])
    return web.Response(text=page, content_type="text/html", charset="utf-8")


async def asset(request: web.Request) -> web.StreamResponse:
    name = request.match_info["name"]
    if name not in ("app.js", "style.css"):
        raise web.HTTPNotFound
    return web.FileResponse(STATIC / name)


async def create_fleet(request: web.Request) -> web.Response:
    body = await _json(request)
    control = request.app[CONTROL]
    await control.create(body.get("nodes"), body.get("scenario"), body.get("seed"))
    return web.json_response({"nodes": control.fleet()}, status=201)


async def get_fleet(request: web.Request) -> web.Response:
    control = request.app[CONTROL]
    return web.json_response({"nodes": control.fleet(), "speed": control.speed, "scenario": control.scenario})


async def post_speed(request: web.Request) -> web.Response:
    control = request.app[CONTROL]
    control.set_speed((await _json(request)).get("factor"))
    return web.json_response({"speed": control.speed})


async def post_scenario(request: web.Request) -> web.Response:
    control = request.app[CONTROL]
    control.set_scenario((await _json(request)).get("scenario"))
    return web.json_response({"scenario": control.scenario})


async def post_fault(request: web.Request) -> web.Response:
    request.app[CONTROL].inject(await _json(request))
    return web.json_response({"accepted": True}, status=202)


async def websocket(request: web.Request) -> web.WebSocketResponse:
    ws = web.WebSocketResponse(heartbeat=20)
    await ws.prepare(request)
    queue: asyncio.Queue[str] = asyncio.Queue()
    clients: set = request.app[CLIENTS]
    clients.add(queue)
    control = request.app[CONTROL]
    for item in control.fleet():
        queue.put_nowait(json.dumps(control.state_message(item["node"], item["state"] == "connected")))
    getter, reader = asyncio.ensure_future(queue.get()), asyncio.ensure_future(ws.receive())
    try:
        while not ws.closed:
            done, _ = await asyncio.wait({getter, reader}, return_when=asyncio.FIRST_COMPLETED)
            if reader in done:
                if reader.result().type in (WSMsgType.CLOSE, WSMsgType.CLOSING, WSMsgType.CLOSED, WSMsgType.ERROR):
                    break
                reader = asyncio.ensure_future(ws.receive())
            if getter in done:
                await ws.send_str(getter.result())
                getter = asyncio.ensure_future(queue.get())
    finally:
        clients.discard(queue)
        getter.cancel()
        reader.cancel()
    return ws


def _publish(app: web.Application, message: dict) -> None:
    text = json.dumps(message)
    for queue in app[CLIENTS]:
        queue.put_nowait(text)


async def _ticker(app: web.Application) -> None:
    control = app[CONTROL]
    while True:
        await asyncio.sleep(FRAME_PERIOD_S)
        control.tick()
        for frame in control.frames():
            _publish(app, frame)


async def _start_ticker(app: web.Application) -> None:
    task = asyncio.create_task(_ticker(app))
    yield
    task.cancel()
    with contextlib.suppress(asyncio.CancelledError):
        await task
    await app[CONTROL].stop()


def create_app(settings: FleetSettings, token: str) -> web.Application:
    app = web.Application(middlewares=[require_token])
    app[TOKEN] = token
    app[CLIENTS] = set()
    app[CONTROL] = FleetController(settings)
    app[CONTROL].broadcast = lambda message: _publish(app, message)
    app.router.add_get("/", index)
    app.router.add_get("/static/{name}", asset)
    app.router.add_get("/ws", websocket)
    app.router.add_get("/api/fleet", get_fleet)
    app.router.add_post("/api/fleet", _guarded(create_fleet))
    app.router.add_post("/api/speed", _guarded(post_speed))
    app.router.add_post("/api/scenario", _guarded(post_scenario))
    app.router.add_post("/api/faults", _guarded(post_fault))
    app.cleanup_ctx.append(_start_ticker)
    return app


async def serve(settings: FleetSettings, port: int = 0, bind: str = "127.0.0.1", token: str | None = None) -> None:
    token = token or secrets.token_urlsafe(24)
    runner = web.AppRunner(create_app(settings, token))
    await runner.setup()
    site = web.TCPSite(runner, bind, port)
    await site.start()
    real_port = runner.addresses[0][1]
    print(f"Interfaz del emulador: http://{bind}:{real_port}/?token={token}", flush=True)
    try:
        await asyncio.Event().wait()
    finally:
        await runner.cleanup()


def run_ui(settings: FleetSettings, port: int = 0, bind: str = "127.0.0.1") -> int:
    """Punto de extensión de `--ui`: sirve la interfaz hasta Ctrl+C."""
    with contextlib.suppress(KeyboardInterrupt):
        asyncio.run(serve(settings, port, bind))
    return 0
