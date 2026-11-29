"""Escenarios de la sesión de mantenimiento en el nodo (FE-62, SPEC-030 R10-R11, ADR-0025, INV-06, INV-07, INV-08).

Frontera S: controladores y reloj simulados; los acuses y resultados se validan contra `contracts/schemas`.
"""

from __future__ import annotations

import asyncio
import json
import sqlite3
import subprocess
from datetime import datetime, timedelta
from pathlib import Path

import pytest
from sim import START, RecordingPublisher, StopClock, contract_examples, settle, validators

from spazia_node.agent import Agent, Controllers
from spazia_node.commands import CommandLog, check_command
from spazia_node.config import NodeConfig
from spazia_node.dispatch import topic_for
from spazia_node.emulator.fleet import FleetSettings, build_fleet
from spazia_node.envelope import UuidV7Generator, utc_iso
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue
from spazia_node.transport.emulation import FaultyPublisher, ShadowRouter

NODE = "node-0001"
SESSION = "0193a5d1-0000-7000-a000-000000000002"
SCHEMAS = validators(("ack", "diagnostic-result"))
DIAGNOSTICS = {
    "diag_system_status": {},
    "diag_service_status": {"service": "agent"},
    "diag_network": {},
    "diag_queue_status": {},
    "diag_tail_logs": {"service": "agent", "lines": 20, "level": "warning"},
    "diag_sensor_read": {"variable": "temperature"},
    "diag_clock": {},
}
_ids = UuidV7Generator()


def _agent(tmp_path: Path, clock: StopClock, publisher: object, sensor: object | None = None) -> Agent:
    sensor = sensor or SimulatedEnvironmentSensor(clock)
    ctl = Controllers(clock, sensor, SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource())
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    return Agent(NODE, NodeConfig(), ctl, queue, publisher, state_dir=tmp_path / "state")


def _close(agent: Agent) -> None:
    agent.commands.close()
    agent.queue.close()


@pytest.fixture
def rig(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    yield agent, clock, publisher
    _close(agent)


def _session(expires_in_s: float = 1800) -> dict:
    return {"session_id": SESSION, "session_expires_at": utc_iso(START + timedelta(seconds=expires_in_s))}


def _command(kind: str, params: dict, *, session: dict | None = None, valid_s: int = 60, issued=START) -> dict:
    return {
        "v": 1,
        "command_id": _ids.next(issued),
        "type": kind,
        "issued_at": utc_iso(issued),
        "expires_at": utc_iso(issued + timedelta(seconds=valid_s)),
        "attempt": 1,
        "params": {**(_session() if session is None else session), **params},
    }


def _run(agent: Agent, clock: StopClock, cmd: dict) -> list[dict]:
    """Entrega la orden por el tema propio y devuelve sus acuses, ya validados contra ack.v1."""
    topic = f"tesis-spazia/{agent.config.env}/v1/{agent.node_id}/commands"
    asyncio.run(agent.handle_message(topic, json.dumps(cmd).encode("utf-8")))
    settle(agent, clock)
    publisher = agent.publisher
    publisher = getattr(publisher, "data", publisher)
    publisher = getattr(publisher, "inner", publisher)
    acks = [a for a in publisher.of_kind("ack") if a["command_id"] == cmd["command_id"]]
    for ack in acks:
        SCHEMAS["ack"].validate(ack)
    return acks


def _outcome(acks: list[dict]) -> list[tuple[str, str | None]]:
    return [(a["state"], a["code"]) for a in acks]


def _result(agent: Agent, clock: StopClock, kind: str, params: dict | None = None) -> dict:
    now = clock.now()
    session = {"session_id": SESSION, "session_expires_at": utc_iso(now + timedelta(minutes=30))}
    chosen = DIAGNOSTICS[kind] if params is None else params
    acks = _run(agent, clock, _command(kind, chosen, session=session, issued=now))
    assert _outcome(acks) == [("received", None), ("executing", None), ("succeeded", None)]
    assert ["result" in a for a in acks] == [False, False, True]
    result = acks[-1]["result"]
    SCHEMAS["diagnostic-result"].validate(result)
    assert result["type"] == kind and datetime.fromisoformat(result["collected_at"]).tzinfo
    assert len(json.dumps(result, ensure_ascii=False).encode("utf-8")) <= 8192
    return result


@pytest.mark.parametrize("kind", sorted(DIAGNOSTICS))
def test_fe62_each_diagnostic_returns_its_contract_result_without_subprocess(rig, monkeypatch, kind):
    def forbidden(*_args, **_kwargs):
        raise AssertionError("un diagnóstico no lanza procesos (ADR-0025)")

    monkeypatch.setattr(subprocess, "Popen", forbidden)
    agent, clock, _ = rig
    assert _result(agent, clock, kind)["truncated"] is False


def test_fe62_the_emulated_node_answers_the_same_diagnostics(tmp_path):
    (node,) = build_fleet(FleetSettings(nodes=1, out=tmp_path))
    try:
        clock = node.agent.ctl.clock
        node.publisher.inner = RecordingPublisher(clock)
        for kind in DIAGNOSTICS:
            _result(node.agent, clock, kind)
        assert _result(node.agent, clock, "diag_service_status", {"service": "broker_client"})["data"]["state"] == (
            "active"
        )
    finally:
        node.agent.commands.close()
        node.close()


@pytest.mark.parametrize(
    "session",
    [
        {},
        {"session_id": SESSION},
        {"session_expires_at": utc_iso(START + timedelta(minutes=30))},
        {"session_id": "sesion-1", "session_expires_at": utc_iso(START + timedelta(minutes=30))},
        {"session_id": SESSION, "session_expires_at": "2026-01-05T12:30:00"},
        {"session_id": SESSION, "session_expires_at": utc_iso(START - timedelta(seconds=61))},
    ],
    ids=["sin-sesion", "sin-vencimiento", "sin-id", "id-invalido", "sin-zona", "vencida"],
)
def test_fe62_diagnostic_without_a_valid_session_fails_and_never_runs(rig, session):
    agent, clock, _ = rig
    read: list[str] = []
    agent.log_source = lambda service, lines, level: read.append(service) or []
    acks = _run(agent, clock, _command("diag_tail_logs", DIAGNOSTICS["diag_tail_logs"], session=session))
    assert _outcome(acks) == [("failed", "session_invalid")]
    assert not read and "result" not in acks[0] and acks[0]["detail"]


def test_fe62_session_accepts_the_sixty_second_clock_tolerance(rig):
    agent, clock, _ = rig
    acks = _run(agent, clock, _command("diag_clock", {}, session=_session(-30)))
    assert acks[-1]["state"] == "succeeded"


@pytest.mark.parametrize("kind", ["restart_service", "sync_time", "flush_queue"])
def test_fe62_maintenance_command_with_an_expired_session_does_not_run(rig, kind):
    agent, clock, _ = rig
    params = {"service": "agent"} if kind == "restart_service" else {}
    acks = _run(agent, clock, _command(kind, params, session=_session(-120), valid_s=300))
    assert _outcome(acks) == [("failed", "session_invalid")]
    assert not agent.restart_requested


@pytest.mark.parametrize("session", [None, {}], ids=["en-sesion", "sin-sesion"])
@pytest.mark.parametrize("kind", ["restart_service", "sync_time", "flush_queue"])
def test_fe62_maintenance_commands_run_with_a_valid_session_and_keep_working_without_it(rig, kind, session):
    agent, clock, _ = rig
    params = {"service": "agent"} if kind == "restart_service" else {}
    acks = _run(agent, clock, _command(kind, params, session=session, valid_s=300))
    assert acks[-1]["state"] == "succeeded" and "result" not in acks[-1]
    assert agent.restart_requested is (kind == "restart_service")


def test_fe62_session_that_expires_while_the_command_waits_stops_it(rig):
    agent, clock, _ = rig
    release = asyncio.Event()

    async def slow_flush(_params: dict) -> str:
        await release.wait()
        return "vaciado"

    agent.commands.handlers["flush_queue"] = slow_flush
    waiting = _command("diag_clock", {}, session=_session(-30))

    async def scenario() -> None:
        first = asyncio.create_task(agent.commands.handle(json.dumps(_command("flush_queue", {})).encode()))
        await asyncio.sleep(0.01)
        second = asyncio.create_task(agent.commands.handle(json.dumps(waiting).encode()))
        await asyncio.sleep(0.01)
        await clock.sleep(45)  # la orden sigue vigente (60 s); la sesión, ya no
        release.set()
        await asyncio.gather(first, second)

    asyncio.run(scenario())
    settle(agent, clock)
    acks = [a for a in agent.publisher.of_kind("ack") if a["command_id"] == waiting["command_id"]]
    assert _outcome(acks) == [("received", None), ("failed", "session_invalid")]


def test_inv06_a_command_on_another_nodes_topic_is_never_run(rig):
    agent, clock, publisher = rig
    cmd = _command("restart_service", {"service": "agent"}, valid_s=300)
    for topic in ("tesis-spazia/dev/v1/node-0002/commands", topic_for("dev", "node-0002", "commands")):
        asyncio.run(agent.handle_message(topic, json.dumps(cmd).encode("utf-8")))
    settle(agent, clock)
    assert not publisher.of_kind("ack") and not agent.restart_requested
    assert _run(agent, clock, cmd)[-1]["state"] == "succeeded"  # la misma orden en el tema propio sí corre


@pytest.mark.parametrize(
    ("name", "document", "valid"),
    [
        case
        for case in contract_examples("command")
        if "session_expires_at" in case[1]["params"] or case[1]["type"].startswith("diag_") or "flush" in case[0]
    ],
    ids=lambda value: value if isinstance(value, str) else "",
)
def test_fe62_node_runs_valid_contract_examples_and_never_the_invalid_ones(tmp_path, name, document, valid):
    clock = StopClock(start=datetime.fromisoformat(document["issued_at"]))
    agent = _agent(tmp_path, clock, RecordingPublisher(clock))
    acks = _run(agent, clock, document)
    assert acks, name
    if valid:
        assert acks[-1]["state"] == "succeeded", name
    else:
        assert acks[-1]["state"] == "failed" and "executing" not in [a["state"] for a in acks], name
        assert not agent.restart_requested
    _close(agent)


@pytest.mark.parametrize(
    ("kind", "params"),
    [
        ("diag_shell", {"cmd": "id"}),
        ("ssh_open", {}),
        ("diag_system_status", {"cmd": "id"}),
        ("diag_service_status", {"service": "sshd"}),
        ("diag_service_status", {"service": "agent; reboot"}),
        ("diag_tail_logs", {"service": "agent", "lines": 0, "level": "error"}),
        ("diag_tail_logs", {"service": "agent", "lines": True, "level": "error"}),
        ("diag_tail_logs", {"service": "agent", "lines": 5, "level": "debug"}),
        ("diag_tail_logs", {"service": "../../etc/shadow", "lines": 5, "level": "error"}),
        ("diag_sensor_read", {"variable": "uv_index; ls"}),
        ("diag_sensor_read", {}),
    ],
)
def test_fe62_anything_outside_the_closed_list_is_rejected(rig, kind, params):
    agent, clock, _ = rig
    cmd = _command(kind, params)
    assert check_command(cmd)
    assert _outcome(_run(agent, clock, cmd)) == [("failed", "invalid_command")]


@pytest.mark.parametrize("variable", ["camera", "people", "image", "frame"])
def test_inv07_camera_and_non_ambient_variables_are_rejected_without_capturing(rig, variable):
    agent, clock, _ = rig
    agent.ctl.counter.count = lambda *_: pytest.fail("un diagnóstico nunca usa la cámara")
    acks = _run(agent, clock, _command("diag_sensor_read", {"variable": variable}))
    assert acks[-1]["state"] == "failed" and acks[-1]["code"] == "invalid_command"
    assert not any("result" in a for a in acks)


class _SilentSensor(SimulatedEnvironmentSensor):
    variables = ("temperature",)
    operational = True

    def available(self) -> bool:
        return self.operational

    def read(self) -> dict[str, float | None]:
        return {"temperature": None}


@pytest.mark.parametrize(("operational", "quality"), [(True, "fault"), (False, "unavailable")])
def test_inv03_sensor_read_without_data_is_null_and_never_zero(tmp_path, operational, quality):
    clock = StopClock()
    sensor = _SilentSensor(clock)
    sensor.operational = operational
    agent = _agent(tmp_path, clock, RecordingPublisher(clock), sensor)
    data = _result(agent, clock, "diag_sensor_read")["data"]
    assert (data["value"], data["quality"]) == (None, quality)
    acks = _run(agent, clock, _command("diag_sensor_read", {"variable": "uv_index"}, issued=clock.now()))
    assert acks[-1]["code"] == "invalid_command"  # este nodo no mide esa variable
    _close(agent)


def test_fe62_sensor_read_returns_the_instant_value_without_publishing_readings(rig):
    agent, clock, publisher = rig
    data = _result(agent, clock, "diag_sensor_read")["data"]
    assert data["quality"] == "ok" and isinstance(data["value"], float) and data["variable"] == "temperature"
    assert not publisher.of_kind("readings")


class _ReadingsDown(RecordingPublisher):
    readings_up = False

    async def publish(self, topic: str, payload: dict) -> bool:
        if topic.endswith("/readings") and not self.readings_up:
            return False
        return await super().publish(topic, payload)


def test_fe62_queue_status_counts_pending_data_and_remembers_the_last_delivery(tmp_path):
    clock = StopClock()
    publisher = _ReadingsDown(clock)
    agent = _agent(tmp_path, clock, publisher)
    for minutes_ago in (3, 2):
        topic = topic_for("dev", NODE, "readings")
        agent.queue.enqueue(topic, {"reason": "periodic"}, START - timedelta(minutes=minutes_ago))
    data = _result(agent, clock, "diag_queue_status")["data"]
    assert data == {"queued": 2, "oldest_at": utc_iso(START - timedelta(minutes=3)), "last_sent_ok_at": None}
    publisher.readings_up = True
    settle(agent, clock)
    data = _result(agent, clock, "diag_queue_status")["data"]
    assert data["queued"] == 0 and data["oldest_at"] is None and data["last_sent_ok_at"]
    _close(agent)


def test_fe62_status_reports_only_what_the_node_measures(rig):
    agent, clock, _ = rig
    asyncio.run(clock.sleep(120))
    status = _result(agent, clock, "diag_system_status")["data"]
    assert status["uptime_s"] >= 120 and status["load_1m"] is None  # el nodo emulado no tiene carga del sistema
    assert status["model_version"] == agent._heartbeat_body(0)["model_version"]
    network = _result(agent, clock, "diag_network")["data"]
    assert network["broker_latency_ms"] == [None, None, None] and network["bytes_last_hour"] is None
    broker = _result(agent, clock, "diag_service_status", {"service": "broker_client"})["data"]
    assert broker["state"] == "unknown" and broker["since_s"] is None
    clock_data = _result(agent, clock, "diag_clock")["data"]
    assert clock_data == {"offset_ms": None, "source": "ntp", "last_sync_at": None}


class _Transport:
    async def reachable(self, _params: object) -> bool:
        return True


class _LinkStub(RecordingPublisher):
    """Lo que el diagnóstico mira de `Link`: transporte, destino y estado del enlace."""

    transport, host, port, thing_name, connected = _Transport(), "broker.test", 8883, NODE, True


def test_fe62_network_probes_the_broker_three_times_and_follows_an_injected_cut(tmp_path):
    clock = StopClock()
    publisher = _LinkStub(clock)
    agent = _agent(tmp_path, clock, publisher)
    latency = _result(agent, clock, "diag_network")["data"]["broker_latency_ms"]
    assert len(latency) == 3 and all(value is not None and value >= 0 for value in latency)
    _close(agent)
    data = FaultyPublisher(RecordingPublisher(clock))
    agent = _agent(tmp_path, clock, ShadowRouter(data, _LinkStub(clock)))
    data.disconnected = True
    collect = agent.commands.handlers
    network = asyncio.run(collect["diag_network"]({}))["data"]
    broker = asyncio.run(collect["diag_service_status"]({"service": "broker_client"}))["data"]
    assert network["broker_latency_ms"] == [None, None, None] and broker["state"] == "inactive"
    _close(agent)


def test_fe62_agent_restarts_in_24_hours_are_counted(tmp_path):
    clock = StopClock()

    def restarts() -> int:
        agent = _agent(tmp_path, clock, RecordingPublisher(clock))
        data = _result(agent, clock, "diag_service_status")["data"]
        _close(agent)
        return data["restarts_24h"]

    assert [restarts(), restarts(), restarts()] == [0, 1, 2]
    asyncio.run(clock.sleep(25 * 3600))
    assert restarts() == 1  # solo el arranque de ahora


def test_inv08_a_repeated_diagnostic_returns_the_stored_result_without_running_again(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    calls: list[str] = []
    cmd = _command("diag_tail_logs", DIAGNOSTICS["diag_tail_logs"])
    results = []
    for attempt in (1, 2):
        agent = _agent(tmp_path, clock, publisher)  # el segundo es el agente tras reiniciar
        entry = {"ts": START, "level": "error", "message": f"fallo {attempt}"}
        agent.log_source = lambda *args, entry=entry: calls.append(args) or [entry]
        results.append(_run(agent, clock, {**cmd, "attempt": attempt})[-1])
        _close(agent)
    assert calls == [("agent", 20, "warning")]
    assert results[-1]["attempt"] == 2 and results[-1]["result"] == results[0]["result"]


def test_fe62_command_log_created_before_the_result_column_still_works(tmp_path):
    path = str(tmp_path / "commands.sqlite")
    old = sqlite3.connect(path)
    old.execute(
        "CREATE TABLE command_log (command_id TEXT PRIMARY KEY, state TEXT NOT NULL, code TEXT, detail TEXT, "
        "handled_at TEXT NOT NULL, executions INTEGER NOT NULL DEFAULT 0)"
    )
    old.commit()
    old.close()
    log = CommandLog(path)
    log.put("c-1", "succeeded", None, None, START, {"type": "diag_clock"})
    assert log.get("c-1") == ("succeeded", None, None) and log.result("c-1") == {"type": "diag_clock"}
    log.close()
