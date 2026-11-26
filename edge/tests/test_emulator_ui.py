"""Interfaz web del emulador (FE-63, RF-29): token, flota, fallas en vivo y réplica de la pantalla OLED."""

from __future__ import annotations

import asyncio
import base64
import json
from pathlib import Path

import aiohttp
from aiohttp.test_utils import TestClient, TestServer

from spazia_node.emulator.fleet import FleetSettings
from spazia_node.emulator.ui import create_app
from spazia_node.hal.oled_font import FONT, render

TOKEN = "tok-prueba_1"
HEAD = {"X-Emulator-Token": TOKEN}


def run(coro):
    return asyncio.run(coro)


async def with_client(tmp_path: Path, scenario):
    app = create_app(FleetSettings(out=tmp_path), TOKEN)
    async with TestClient(TestServer(app)) as client:
        await scenario(client)


def test_sin_token_todo_es_401(tmp_path):
    async def scenario(client):
        for method, path in (
            ("get", "/"),
            ("get", "/api/fleet"),
            ("post", "/api/fleet"),
            ("get", "/ws"),
            ("get", "/static/app.js"),
        ):
            assert (await getattr(client, method)(path)).status == 401
        assert (await client.get("/", headers={"X-Emulator-Token": "otro"})).status == 401

    run(with_client(tmp_path, scenario))


def test_pagina_en_espanol_sin_recursos_externos(tmp_path):
    async def scenario(client):
        page = await (await client.get(f"/?token={TOKEN}")).text()
        assert 'lang="es"' in page and TOKEN in page
        assert "http://" not in page and "https://" not in page
        for name in ("app.js", "style.css"):
            assert (await client.get(f"/static/{name}?token={TOKEN}")).status == 200
        assert (await client.get(f"/static/otro.js?token={TOKEN}")).status == 404

    run(with_client(tmp_path, scenario))


def test_flota_validaciones_y_alias(tmp_path):
    async def scenario(client):
        for bad in ({"nodes": 51}, {"nodes": 0}, {"nodes": "3"}, {"nodes": 2, "scenario": "x"}):
            response = await client.post("/api/fleet", json=bad, headers=HEAD)
            assert response.status == 422 and (await response.json())["detail"]
        assert (await client.post("/api/fleet", data="no-json", headers=HEAD)).status == 422
        assert (await client.post("/api/speed", json={"factor": 61}, headers=HEAD)).status == 422
        assert (await client.post("/api/faults", json={"kind": "x"}, headers=HEAD)).status == 422
        created = await client.post("/api/fleet", json={"nodes": 3, "seed": 2}, headers=HEAD)
        assert created.status == 201
        fleet = (await (await client.get("/api/fleet", headers=HEAD)).json())["nodes"]
        assert [n["alias"] for n in fleet] == ["Nodo 1", "Nodo 2", "Nodo 3"]
        assert {n["state"] for n in fleet} == {"connected"}
        assert (await client.post("/api/speed", json={"factor": 30}, headers=HEAD)).status == 200
        assert (await client.post("/api/scenario", json={"scenario": "heat_wave"}, headers=HEAD)).status == 200
        assert (await client.post("/api/scenario", json={"scenario": "nada"}, headers=HEAD)).status == 422

    run(with_client(tmp_path, scenario))


def test_desconexion_en_vivo_y_pantalla(tmp_path):
    async def scenario(client):
        assert (await client.post("/api/fleet", json={"nodes": 3}, headers=HEAD)).status == 201
        ws = await client.ws_connect(f"/ws?token={TOKEN}")
        fault = {"kind": "disconnect", "node": 2, "start_s": 0, "duration_s": 600}
        assert (await client.post("/api/faults", json=fault, headers=HEAD)).status == 202
        states, frames = {}, {}
        async with asyncio.timeout(15):
            while not (states.get(2) == "disconnected" and {1, 2, 3} <= frames.keys()):
                message = json.loads((await ws.receive()).data)
                if message["type"] == "state":
                    states[message["node"]] = message["state"]
                else:
                    frames[message["node"]] = message
        assert states.get(1, "connected") == "connected"
        frame = frames[1]
        assert any(base64.b64decode(frame["frame"]))  # ya dibujada desde el primer envío
        assert (frame["width"], frame["height"]) == (128, 64) and len(base64.b64decode(frame["frame"])) == 1024
        fleet = (await (await client.get("/api/fleet", headers=HEAD)).json())["nodes"]
        assert fleet[1]["state"] == "disconnected" and fleet[0]["state"] == "connected"
        await ws.close()

    run(with_client(tmp_path, scenario))


def test_flota_escribe_los_archivos_de_salida(tmp_path):
    async def scenario(client):
        await client.post("/api/fleet", json={"nodes": 2}, headers=HEAD)
        async with asyncio.timeout(15):
            while not all(
                (tmp_path / f"emu-node-0{i}.jsonl").exists() and (tmp_path / f"emu-node-0{i}.jsonl").stat().st_size
                for i in (1, 2)
            ):
                await asyncio.sleep(0.2)

    run(with_client(tmp_path, scenario))


def test_replica_de_pantalla_dibuja_texto():
    assert len(FONT) == 95
    frame = render(["Hola", "áñ"])
    assert len(frame) == 1024 and frame[:5] == FONT[ord("H") - 32] and any(frame[128:133])
    assert render([]) == bytes(1024) and render(["x" * 99] * 12)[:1] is not None


def test_arranque_imprime_url_con_token(tmp_path):
    async def scenario():
        import contextlib
        import io
        import re

        from spazia_node.emulator.ui import serve

        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            task = asyncio.create_task(serve(FleetSettings(out=tmp_path), 0))
            await asyncio.sleep(0.3)
        match = re.search(r"http://127\.0\.0\.1:(\d+)/\?token=([A-Za-z0-9_-]+)", out.getvalue())
        assert match
        async with aiohttp.ClientSession() as session:
            assert (await session.get(f"http://127.0.0.1:{match[1]}/")).status == 401
            assert (await session.get(f"http://127.0.0.1:{match[1]}/?token={match[2]}")).status == 200
        task.cancel()

    run(scenario())
