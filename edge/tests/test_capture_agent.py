"""Captura y validación atendidas por el agente en servicio y por el nodo emulado (SPEC-024 R5, R8, R11; FE-67, FE-69;
INV-07). Frontera S: enlace MQTT en memoria, controladores simulados (y cámara real sin hardware en un caso).
"""

from __future__ import annotations

import asyncio
import builtins
import json
from datetime import timedelta

import pytest
from sim import START, RecordingPublisher, StopClock, contract_examples, settle, validators

from spazia_node import service
from spazia_node.agent import Agent
from spazia_node.capture import jpeg
from spazia_node.capture.wiring import attach
from spazia_node.config import NodeConfig
from spazia_node.emulator.faults import FaultPlan
from spazia_node.emulator.node import EmulatedNode
from spazia_node.emulator.scenarios import ScenarioState
from spazia_node.envelope import UuidV7Generator, utc_iso
from spazia_node.queue import OutboxQueue
from spazia_node.transport import FakeTransport
from spazia_node.transport.emulation import FaultyPublisher
from spazia_node.vision.frames import SimulatedFrameSource
from spazia_node.vision.params_schema import schema_ref

THING = "0192f0a0-0000-7000-8000-0000000000bb"
SHADOW = f"$aws/things/{THING}/shadow/name/config"
COMMANDS = f"tesis-spazia/dev/v1/{THING}/commands"
SESSION = "0192f0a0-0000-7000-8000-0000000000aa"
JPEG_MAGIC = b"\xff\xd8\xff"


def desired() -> dict:
    """Deseado completo del ejemplo `get-accepted-in-sync` del contrato (visión habilitada)."""
    docs = {name: doc for name, doc, _ in contract_examples("shadow-config")}
    return docs["get-accepted-in-sync.json"]["state"]["desired"]


def shadow_document() -> bytes:
    return json.dumps({"state": {"desired": desired()}}).encode()


def command(kind: str, at, **params) -> tuple[str, bytes]:
    cmd = {"v": 1, "command_id": UuidV7Generator().next(at), "type": kind, "attempt": 1}
    cmd |= {"issued_at": utc_iso(at), "expires_at": utc_iso(at + timedelta(seconds=300)), "params": params}
    validators(("command",))["command"].validate(cmd)
    return cmd["command_id"], json.dumps(cmd).encode()


def run_service(tmp_path, monkeypatch, controllers: dict) -> tuple[FakeTransport, dict[str, str]]:
    """Corre `serve` con el broker en memoria: Shadow, captura, imagen de configuración, validación y reinicio."""
    monkeypatch.setattr(service, "notify", lambda _message: None)
    transport = FakeTransport()
    clock = StopClock(end=START + timedelta(hours=2))
    script = [
        ("shadow", {}),
        ("capture_snapshot", {"max_width_px": 320, "reply_qos": 0}),
        ("capture_config_image", {"max_width_px": 200}),
        ("run_validation_capture", {"session_id": SESSION, "duration_s": 60, "every_s": 15}),
        ("restart_service", {"service": "agent"}),
    ]
    ids: dict[str, str] = {}

    def idle(now) -> bool:
        """Las órdenes son exclusivas: la siguiente se entrega 2 min después del acuse final de la anterior."""
        if not ids:
            return True
        last = list(ids.values())[-1]
        acks = [json.loads(p) for _, p, _ in messages(transport, "/ack")]
        ends = [a["sent_at"] for a in acks if a["command_id"] == last and a["state"] in ("succeeded", "failed")]
        return bool(ends) and ends[-1] <= utc_iso(now - timedelta(minutes=2))

    def hook(c: StopClock) -> None:
        if not (script and transport.connected and (c.now() - START).total_seconds() >= 60 and idle(c.now())):
            return
        kind, params = script.pop(0)
        if kind == "shadow":
            asyncio.ensure_future(transport.deliver(f"{SHADOW}/get/accepted", shadow_document()))
            return
        ids[kind], payload = command(kind, c.now(), **params)
        asyncio.ensure_future(transport.deliver(COMMANDS, payload))

    clock.hook = hook
    settings = {"thing_name": THING, "endpoint": "example-ats.iot", "env": "dev", "state_dir": str(tmp_path)}
    settings["controllers"] = controllers
    ctl = service.build_controllers(NodeConfig.from_dict(settings), tmp_path, clock)
    assert asyncio.run(service.serve(settings, transport, ctl)) == service.EXIT_RESTART
    return transport, ids


def messages(transport: FakeTransport, suffix: str) -> list[tuple[str, bytes, int]]:
    return [m for m in transport.published if m[0].endswith(suffix)]


def final_acks(transport: FakeTransport) -> dict[str, tuple[str, str | None]]:
    """Último estado acusado de cada orden, tras validar todos los acuses contra el contrato."""
    schema, result = validators(("ack",))["ack"], {}
    for _, payload, _ in messages(transport, "/ack"):
        body = json.loads(payload)
        schema.validate(body)
        result[body["command_id"]] = (body["state"], body["code"])
    return result


def reported(transport: FakeTransport) -> list[dict]:
    schema = validators(("shadow-reported",))["shadow-reported"]
    bodies = [json.loads(p)["state"]["reported"] for _, p, _ in messages(transport, "config/update")]
    for body in bodies:
        schema.validate(body)
    return bodies


def test_el_servicio_atiende_captura_y_validacion_y_reporta_la_vision(tmp_path, monkeypatch):
    transport, ids = run_service(tmp_path, monkeypatch, {})
    acks = final_acks(transport)
    for kind, width_limit in (("capture_snapshot", 320), ("capture_config_image", 200)):
        [(topic, image, qos)] = messages(transport, f"/snapshots/{ids[kind]}")
        assert topic == f"tesis-spazia/dev/v1/{THING}/snapshots/{ids[kind]}" and qos == 0
        assert image.startswith(JPEG_MAGIC) and len(image) <= 102_400
        assert jpeg.dimensions(image)[0] == width_limit and acks[ids[kind]] == ("succeeded", None)
    [(topic, payload, qos)] = messages(transport, f"/v1/{THING}/validation")  # validation.v1 por la cola local
    result = json.loads(payload)
    validators(("validation",))["validation"].validate(result)
    assert topic == f"$aws/rules/tesis_spazia_dev_ingest/v1/{THING}/validation" and qos == 1
    assert (result["part"], result["parts"]) == (1, 1) and result["reason"] == "on_demand"
    assert result["command_id"] == ids["run_validation_capture"] and result["session_id"] == SESSION
    assert len(result["samples"]) == 4 and result["zones_version"] == desired()["vision"]["zones_version"]
    assert acks[ids["run_validation_capture"]] == ("succeeded", None)
    states = reported(transport)
    assert states[0]["vision_operational"] is False  # antes de recibir los parámetros de visión
    assert states[-1]["vision_operational"] is True
    assert all(s["agent_params_schema_ref"] == schema_ref() for s in states)
    assert not [p for p in tmp_path.rglob("*") if p.suffix.lower() in (".jpg", ".jpeg", ".png")]


def test_sin_conteo_operativo_el_servicio_responde_error_sin_imagen(tmp_path, monkeypatch):
    transport, ids = run_service(tmp_path, monkeypatch, {"count_source": "real"})  # sin cámara instalada
    acks = final_acks(transport)
    schema = validators(("snapshot-error",))["snapshot-error"]
    for kind in ("capture_snapshot", "capture_config_image"):
        [(_, payload, qos)] = messages(transport, f"/snapshots/{ids[kind]}")
        body = json.loads(payload)
        schema.validate(body)
        assert body == {"v": 1, "command_id": ids[kind], "error": "not_operational"} and qos == 0
        assert acks[ids[kind]] == ("failed", "not_operational")
    assert acks[ids["run_validation_capture"]] == ("failed", "not_operational")
    assert not [m for m in transport.published if m[0].endswith("/validation")]
    assert {s["vision_operational"] for s in reported(transport)} == {False}


def test_la_caida_de_la_camara_se_vuelve_a_reportar(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    ctl = service.build_controllers(NodeConfig(), tmp_path, clock)
    agent = Agent(THING, NodeConfig(), ctl, OutboxQueue(str(tmp_path / "queue.sqlite")), publisher)
    source = SimulatedFrameSource(seed=3)
    attach(agent, publisher, source)
    update = f"{SHADOW}/update"

    def values() -> list[bool]:
        return [p["state"]["reported"]["vision_operational"] for _, t, p in publisher.sent if t == update]

    try:
        asyncio.run(agent.handle_message(f"{SHADOW}/get/accepted", shadow_document()))
        settle(agent, clock)
        before = values()
        settle(agent, clock)
        assert values() == before and before[-1] is True  # sin cambios no se repite
        source.camera_up = False
        settle(agent, clock)
        assert values() == [*before, False]
    finally:
        agent.commands.close()
        agent.queue.close()


@pytest.fixture
def emulated():
    clock = StopClock()
    recorder = RecordingPublisher(clock)
    images: list[tuple[str, bytes, int]] = []

    async def reply(topic: str, payload: bytes, qos: int) -> bool:
        images.append((topic, payload, qos))
        return True

    node = EmulatedNode(0, THING, START, 7, FaultPlan([]), ScenarioState("normal_day"), FaultyPublisher(recorder),
                        baseline_dropouts=False, reply=reply)  # fmt: skip
    yield node, recorder, images
    node.close()


def send(node: EmulatedNode, kind: str, **params) -> str:
    command_id, payload = command(kind, node.agent.ctl.clock.now(), **params)
    asyncio.run(node.agent.handle_message(COMMANDS, payload))
    return command_id


def test_el_nodo_emulado_responde_igual_que_el_real(emulated):
    node, recorder, images = emulated
    first = send(node, "capture_snapshot", max_width_px=320)
    assert json.loads(images[0][1]) == {"v": 1, "command_id": first, "error": "not_operational"}
    asyncio.run(node.agent.handle_message(f"{SHADOW}/get/accepted", shadow_document()))
    second = send(node, "capture_snapshot", max_width_px=320)
    topic, image, qos = images[1]
    assert topic.endswith(f"/snapshots/{second}") and qos == 0 and image.startswith(JPEG_MAGIC)
    command_id, payload = command("run_validation_capture", node.agent.ctl.clock.now(), session_id=SESSION,
                                  duration_s=60, every_s=30)  # fmt: skip

    async def validate() -> None:  # la sesión corre en segundo plano dentro del mismo bucle
        await node.agent.handle_message(COMMANDS, payload)
        await node.capture.validation.wait()
        for _ in range(2):  # cada minuto del emulador publica un pendiente del Shadow (`get` y luego `update`)
            await node.step()

    asyncio.run(validate())
    [result] = [p for _, t, p in recorder.sent if t.endswith(f"/v1/{THING}/validation")]
    validators(("validation",))["validation"].validate(result)
    assert result["command_id"] == command_id and len(result["samples"]) == 2
    states = [p["state"]["reported"] for _, t, p in recorder.sent if t == f"{SHADOW}/update"]
    schema = validators(("shadow-reported",))["shadow-reported"]
    for state in states:
        schema.validate(state)
    assert states[-1]["vision_operational"] is True and states[-1]["agent_params_schema_ref"] == schema_ref()


def test_la_rafaga_del_emulador_no_copia_mensajes_sin_sobre(emulated):
    node, recorder, _ = emulated

    async def go() -> None:
        await node.step()
        await node.agent.handle_message(f"{SHADOW}/get/accepted", shadow_document())
        sent = len(recorder.sent)
        assert await node.publisher.burst(2) == 2
        assert all("msg_id" in p and "state" not in p for _, _, p in recorder.sent[sent:])

    asyncio.run(go())


def test_el_nodo_emulado_no_escribe_la_imagen(monkeypatch):
    recorder = RecordingPublisher(StopClock())
    node = EmulatedNode(0, THING, START, 7, FaultPlan([]), ScenarioState("normal_day"), FaultyPublisher(recorder))
    try:
        asyncio.run(node.agent.handle_message(f"{SHADOW}/get/accepted", shadow_document()))
        real_open, writes = builtins.open, []

        def spy(file, mode="r", *args, **kwargs):
            if set(mode) & set("wax+"):
                writes.append(file)
            return real_open(file, mode, *args, **kwargs)

        monkeypatch.setattr(builtins, "open", spy)
        send(node, "capture_snapshot", max_width_px=320)
        monkeypatch.undo()
        asyncio.run(node.step())
        assert writes == [] and "succeeded" in [p["state"] for _, t, p in recorder.sent if t.endswith("/ack")]
    finally:
        node.close()
