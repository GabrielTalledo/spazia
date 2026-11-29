"""Pruebas del Shadow `config` (R34, D-28). Frontera S: controladores simulados (y reales sin hardware en una)."""

from __future__ import annotations

import asyncio
import copy
import json
from datetime import timedelta
from pathlib import Path

import pytest
from sim import START, RecordingPublisher, StopClock, contract_examples, run_sim, settle, validators

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.real import RealBuzzer, RealCountSource, RealDisplay, RealEnvironmentSensor
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue
from spazia_node.shadow import validate_node_config

THING = "node-0001"
MOUNT = {"sensor_head": {"location": "facade", "distance_m": 20, "floor": 2}, "uv_diffuser_factor": None}
UPDATE = f"$aws/things/{THING}/shadow/name/config/update"


def _desired() -> dict:
    """Deseado completo del ejemplo `get-accepted-in-sync` del contrato (versión 7)."""
    docs = {name: doc for name, doc, _ in contract_examples("shadow-config")}
    return copy.deepcopy(docs["get-accepted-in-sync.json"]["state"]["desired"])


def _agent(tmp_path: Path, clock: StopClock, publisher: RecordingPublisher, real: bool = False) -> Agent:
    if real:
        parts = (RealEnvironmentSensor(), RealDisplay(), RealBuzzer(), RealCountSource())
    else:
        parts = (SimulatedEnvironmentSensor(clock), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource())
    ctl = Controllers(clock, *parts)
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    return Agent(THING, NodeConfig(mount=MOUNT), ctl, queue, publisher, state_dir=tmp_path / "state")


def _reported(publisher: RecordingPublisher) -> list[dict]:
    return [p["state"]["reported"] for _, t, p in publisher.sent if t == UPDATE]


def _close(agent: Agent) -> None:
    agent.commands.close()
    agent.queue.close()


def test_r34_validator_agrees_with_node_config_contract_examples():
    examples = contract_examples("node-config")
    assert examples
    for name, doc, valid in examples:
        assert (validate_node_config(doc) is None) == valid, name


@pytest.mark.parametrize(
    ("path", "value"),
    [
        (("sampling", "read_every_s"), 61),
        (("publishing", "heartbeat_every_s"), 29),
        (("publishing", "on_change"), "yes"),
        (("schedule", "active"), "7-22"),
        (("variables",), ["uv_index", "uv_index"]),
        (("alarms", "offline_rules"), [{"var": "uv_index"}]),
        (("display", "pages"), ["Now"]),
        (("vision", "model"), "people"),
        (("version",), 0),
    ],
)
def test_r34_validator_rejects_what_the_schema_rejects(path, value):
    schema = validators(("node-config",))["node-config"]
    doc = _desired()
    target = doc
    for key in path[:-1]:
        target = target[key]
    target[path[-1]] = value
    assert list(schema.iter_errors(doc))
    assert validate_node_config(doc) is not None


PROFILE = {
    "version": 0,
    "reading_interval_s": 10,
    "heartbeat_interval_s": 600,
    "capture_interval_s": None,
    "display_template": "maintenance",
}
_ABSENT = object()


@pytest.mark.parametrize(
    ("field", "value"),
    [
        ("version", -1),
        ("version", None),
        ("reading_interval_s", 9),
        ("reading_interval_s", 3601),
        ("heartbeat_interval_s", 29),
        ("heartbeat_interval_s", 601),
        ("heartbeat_interval_s", True),
        ("capture_interval_s", 9),
        ("capture_interval_s", 3601),
        ("capture_interval_s", "60"),
        ("display_template", "normal"),
        *((name, _ABSENT) for name in PROFILE if name != "capture_interval_s"),
    ],
)
def test_r34_validator_rejects_mode_profile_that_the_schema_rejects(field, value):
    schema = validators(("node-config",))["node-config"]
    doc = _desired() | {"mode": "maintenance", "mode_profile": dict(PROFILE)}
    assert not list(schema.iter_errors(doc))
    assert validate_node_config(doc) is None
    if value is _ABSENT:
        del doc["mode_profile"][field]
    else:
        doc["mode_profile"][field] = value
    assert list(schema.iter_errors(doc))
    assert validate_node_config(doc) is not None


def test_r34_mode_profile_without_capture_interval_is_valid():
    """El Shadow borra las claves nulas: ausente equivale a nulo (visión en pausa)."""
    profile = {k: v for k, v in PROFILE.items() if k != "capture_interval_s"}
    doc = _desired() | {"mode": "maintenance", "mode_profile": profile}
    assert not list(validators(("node-config",))["node-config"].iter_errors(doc))
    assert validate_node_config(doc) is None


@pytest.mark.parametrize(
    ("key", "value"),
    [("mode", "party"), ("mode", None), ("mode", ["event"]), ("mode_profile", None), ("mode_profile", [])],
)
def test_r34_validator_rejects_mode_and_profile_of_wrong_shape(key, value):
    schema = validators(("node-config",))["node-config"]
    doc = _desired() | {key: value}
    assert list(schema.iter_errors(doc))
    assert validate_node_config(doc) is not None


def test_r34_get_applies_persists_atomically_and_reports_capabilities_and_mount(tmp_path):
    clock, schema = StopClock(), validators(("shadow-reported",))["shadow-reported"]
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}, "version": 12}))
    settle(agent, clock)
    (reported,) = _reported(publisher)
    assert not list(schema.iter_errors(reported))
    assert reported["config_version"] == 7 and reported["config_error"] is None
    assert reported["capabilities"]["variables"] == ["temperature", "relative_humidity", "uv_index"]
    assert all(reported["capabilities"]["modules"].values())
    assert reported["mount"] == MOUNT
    assert agent.config.offline_rules == [{"var": "uv_index", "gte": 8}]
    state = tmp_path / "state"
    assert (state / "config.json").exists() and not list(state.glob("*.tmp"))
    _close(agent)
    restarted = _agent(tmp_path, clock, RecordingPublisher(clock))
    assert restarted.config.config_version == 7
    assert restarted.config.offline_rules == [{"var": "uv_index", "gte": 8}]
    _close(restarted)


def test_r34_invalid_delta_is_not_applied_and_error_is_reported(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    asyncio.run(agent.handle_shadow_delta({"version": 13, "state": {"version": 8, "publishing": {"every_s": 10}}}))
    settle(agent, clock)
    last = _reported(publisher)[-1]
    assert last["config_version"] == 7
    assert "publishing.every_s" in last["config_error"]
    assert agent.config.publish_every_s == 60
    saved = json.loads((tmp_path / "state" / "config.json").read_text(encoding="utf-8"))
    assert saved["version"] == 7
    _close(agent)


def test_r34_delta_merges_over_applied_document(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    asyncio.run(agent.handle_shadow_delta({"state": {"version": 8, "publishing": {"every_s": 120}}}))
    settle(agent, clock)
    assert agent.config.config_version == 8
    assert agent.config.publish_every_s == 120
    assert agent.config.heartbeat_every_s == 300 and agent.config.active == "07:00-22:00"
    assert _reported(publisher)[-1]["config_error"] is None
    _close(agent)


def test_r34_real_controllers_without_hardware_report_modules_not_operational(tmp_path):
    clock, schema = StopClock(), validators(("shadow-reported",))["shadow-reported"]
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher, real=True)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    settle(agent, clock)
    (reported,) = _reported(publisher)
    assert not list(schema.iter_errors(reported))
    assert reported["capabilities"] == {
        "variables": [],
        "modules": {"environment": False, "display": False, "buzzer": False, "vision": False},
    }
    _close(agent)


def test_r34_report_is_retried_by_the_loop_when_the_link_was_down(tmp_path):
    clock = StopClock(end=START + timedelta(seconds=30))
    publisher = RecordingPublisher(clock)
    publisher.up = False
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    assert not _reported(publisher)
    publisher.up = True
    run_sim(agent.run())
    assert [r["config_version"] for r in _reported(publisher)] == [7]
    _close(agent)


GET = f"$aws/things/{THING}/shadow/name/config/get"


def test_r34_agent_alone_requests_get_and_reports_after_restart_and_after_reconnect(tmp_path):
    first = _agent(tmp_path, StopClock(), RecordingPublisher(StopClock()))
    asyncio.run(first.handle_shadow_get({"state": {"desired": _desired()}}))
    _close(first)
    outage = (START + timedelta(minutes=3), START + timedelta(minutes=6))
    clock = StopClock(end=START + timedelta(minutes=10))
    publisher = RecordingPublisher(clock)

    def hook(c):
        publisher.up = not outage[0] <= c.now() < outage[1]

    clock.hook = hook
    agent = _agent(tmp_path, clock, publisher)
    run_sim(agent.run())  # nadie contesta `get`: el agente reporta por su cuenta lo que tiene aplicado
    gets = [t for t, topic, _ in publisher.sent if topic == GET]
    reports = [(t, p["state"]["reported"]) for t, topic, p in publisher.sent if topic == UPDATE]
    assert gets[0] < outage[0] and any(t >= outage[1] for t in gets)
    assert reports[0][0] < outage[0] and any(t >= outage[1] for t, _ in reports)
    schema = validators(("shadow-reported",))["shadow-reported"]
    for _, body in reports:
        assert not list(schema.iter_errors(body))
        assert body["config_version"] == 7 and body["mount"] == MOUNT
        assert body["capabilities"]["variables"] == ["temperature", "relative_humidity", "uv_index"]
    _close(agent)


class ReadOnlySensor:
    """Sensor con solo la interfaz original (`read`), sin `available` ni `variables` (CP-04)."""

    def read(self) -> dict[str, float | None]:
        return {"temperature": None, "relative_humidity": None, "uv_index": None}


def test_cp04_sensor_with_only_read_applies_shadow_and_seals_nulls_with_n_zero(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=5))
    publisher = RecordingPublisher(clock)
    parts = (ReadOnlySensor(), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource())
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    agent = Agent(THING, NodeConfig(mount=MOUNT), Controllers(clock, *parts), queue, publisher, state_dir=tmp_path)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    settle(agent, clock)
    assert agent.config.config_version == 7
    assert _reported(publisher)[-1]["capabilities"]["modules"]["environment"] is True
    run_sim(agent.run())
    minutes = [m for p in publisher.of_kind("readings") for m in p["readings"]]
    assert minutes and all(
        v == {"mean": None, "min": None, "max": None, "n": 0} for m in minutes for v in m["values"].values()
    )
    _close(agent)


@pytest.mark.parametrize("deadband", ["2", -1, None, True])
def test_r34_rule_with_non_numeric_or_negative_deadband_is_rejected(deadband):
    doc = _desired()
    doc["alarms"]["offline_rules"] = [{"var": "uv_index", "gte": 8, "deadband": deadband}]
    assert validate_node_config(doc) is not None
    doc["alarms"]["offline_rules"][0]["deadband"] = 0.5
    assert validate_node_config(doc) is None


def test_r34_document_that_cannot_be_built_is_neither_saved_nor_applied(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    broken = _desired() | {"version": 8}
    broken["schedule"]["tz"] = "Mars/Olympus_Mons"  # forma válida, zona inexistente: falla al construir el horario
    asyncio.run(agent.handle_shadow_get({"state": {"desired": broken}}))
    settle(agent, clock)
    last = _reported(publisher)[-1]
    assert last["config_version"] == 7 and "no aplicable" in last["config_error"]
    assert agent.config.tz == "America/Lima"
    saved = json.loads((tmp_path / "state" / "config.json").read_text(encoding="utf-8"))
    assert saved["version"] == 7  # lo persistido sigue siendo lo último aplicado
    _close(agent)


@pytest.mark.parametrize("content", ["{no es json", "BROKEN_TZ"])
def test_r34_restore_with_invalid_saved_config_falls_back_to_base_and_emits_event(tmp_path, content):
    state = tmp_path / "state"
    state.mkdir()
    if content == "BROKEN_TZ":
        doc = _desired()
        doc["schedule"]["tz"] = "Mars/Olympus_Mons"
        content = json.dumps(doc)
    (state / "config.json").write_text(content, encoding="utf-8")
    clock = StopClock(end=START + timedelta(seconds=30))
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    assert agent.config.config_version == NodeConfig().config_version and agent.config.tz == "America/Lima"
    run_sim(agent.run())
    schema = validators(("event",))["event"]
    failed = [e for e in publisher.of_kind("event") if e["code"] == "deploy_failed"]
    assert len(failed) == 1 and not list(schema.iter_errors(failed[0]))
    assert failed[0]["detail"]["stage"] == "restore_config"
    _close(agent)


def test_r34_repeated_applied_delta_is_not_reported_again(tmp_path):
    """Un delta ya aplicado no se reporta otra vez: AWS IoT lo reenviaría sin fin."""
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired()}}))
    delta = {"state": {"version": 8, "publishing": {"every_s": 120}}}
    asyncio.run(agent.handle_shadow_delta(delta))
    settle(agent, clock)
    before = len(_reported(publisher))
    asyncio.run(agent.handle_shadow_delta(delta))
    settle(agent, clock)
    assert len(_reported(publisher)) == before
    assert agent.config.config_version == 8
    _close(agent)
