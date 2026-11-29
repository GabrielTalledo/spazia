"""Modos del nodo (SPEC-027 R14-R15, FE-59, D-06, D-28, INV-06). Frontera S: controladores y reloj simulados."""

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
from spazia_node.envelope import UuidV7Generator, utc_iso
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue

THING = "node-0001"
SHADOW = f"$aws/things/{THING}/shadow/name/config"
COMMANDS = f"tesis-spazia/dev/v1/{THING}/commands"
# Semillas de node_mode_profile (SPEC-027 §2.1).
NORMAL = {"version": 1, "reading_interval_s": 60, "heartbeat_interval_s": 60, "capture_interval_s": 300}
EVENT = {"version": 1, "reading_interval_s": 30, "heartbeat_interval_s": 60, "capture_interval_s": 60}
MAINTENANCE = {"version": 1, "reading_interval_s": 300, "heartbeat_interval_s": 120}  # sin captura: el Shadow la borra
TEMPLATES = {"normal": "standard", "event": "event", "maintenance": "maintenance"}
PROFILES = {"normal": NORMAL, "event": EVENT, "maintenance": MAINTENANCE}


def _desired(mode: str, version: int = 7) -> dict:
    docs = {name: doc for name, doc, _ in contract_examples("shadow-config")}
    desired = copy.deepcopy(docs["get-accepted-in-sync.json"]["state"]["desired"])
    profile = PROFILES[mode] | {"display_template": TEMPLATES[mode]}
    return desired | {"version": version, "mode": mode, "mode_profile": profile}


def _agent(tmp_path: Path, clock: StopClock, publisher: RecordingPublisher) -> Agent:
    ctl = Controllers(
        clock, SimulatedEnvironmentSensor(clock), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource()
    )
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    return Agent(THING, NodeConfig(), ctl, queue, publisher, state_dir=tmp_path / "state")


def _close(agent: Agent) -> None:
    agent.commands.close()
    agent.queue.close()


def _reported(publisher: RecordingPublisher) -> list[dict]:
    return [p["state"]["reported"] for _, t, p in publisher.sent if t == f"{SHADOW}/update"]


def _events(publisher: RecordingPublisher, code: str) -> list[dict]:
    return [e for e in publisher.of_kind("event") if e["code"] == code]


def _command(kind: str, params: dict) -> bytes:
    cmd = {
        "v": 1,
        "command_id": UuidV7Generator().next(START),
        "type": kind,
        "issued_at": utc_iso(START),
        "expires_at": utc_iso(START + timedelta(seconds=60)),
        "attempt": 1,
        "params": params,
    }
    return json.dumps(cmd).encode("utf-8")


def _sent_at(publisher: RecordingPublisher, kind: str, after) -> list:
    return [ts for ts, t, _ in publisher.sent if t.endswith("/" + kind) and ts >= after]


def test_r14_r15_maintenance_to_event_changes_cadence_and_reports_the_mode(tmp_path):
    """Emulador en mantenimiento (lecturas cada 300 s, visión en pausa); el espacio pasa a `event` a los 20 min."""
    switch_at, end = START + timedelta(minutes=20), START + timedelta(minutes=40)
    clock = StopClock(end=end)
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired("maintenance")}}))
    sent: list = []

    def hook(c: StopClock) -> None:
        if not sent and c.now() >= switch_at:
            sent.append(asyncio.ensure_future(agent.handle_message(f"{SHADOW}/update/delta", _delta("event"))))

    clock.hook = hook
    run_sim(agent.run())
    before = [ts for ts in _sent_at(publisher, "readings", START + timedelta(minutes=2)) if ts < switch_at]
    after = _sent_at(publisher, "readings", switch_at + timedelta(minutes=2))
    assert all(ts.minute % 5 == 0 for ts in before) and 3 <= len(before) <= 4
    assert len(after) >= 15  # cada minuto cerrado: el periodo de 30 s cae en cada borde de minuto
    assert not [ts for ts in _sent_at(publisher, "occupancy", START) if ts < switch_at]
    assert len(_sent_at(publisher, "occupancy", switch_at)) >= 15
    assert agent.config.publish_every_s == 30 and agent.config.heartbeat_every_s == 60
    assert _reported(publisher)[-1]["mode"] == "event"
    changed = _events(publisher, "mode_changed")
    assert [e["detail"] for e in changed] == [
        {"mode": "maintenance", "profile_version": 1},
        {"mode": "event", "profile_version": 1},
    ]
    event_schema = validators(("event",))["event"]
    assert all(not list(event_schema.iter_errors(e)) for e in changed)
    assert agent.ctl.display.lines[-1] == "Modo evento"
    _close(agent)


def _delta(mode: str, version: int = 8) -> bytes:
    profile = PROFILES[mode] | {"display_template": TEMPLATES[mode]}
    return json.dumps({"state": {"version": version, "mode": mode, "mode_profile": profile}}).encode("utf-8")


def test_r15_reported_mode_validates_and_mode_changed_is_emitted_once(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired("normal")}}))
    settle(agent, clock)
    asyncio.run(agent.handle_shadow_delta(json.loads(_delta("event"))))
    asyncio.run(agent.handle_shadow_delta(json.loads(_delta("event"))))  # repetida: sin aviso nuevo
    settle(agent, clock)
    schema = validators(("shadow-reported",))["shadow-reported"]
    assert all(not list(schema.iter_errors(r)) for r in _reported(publisher))
    assert [r["mode"] for r in _reported(publisher)] == ["normal", "event"]
    details = [e["detail"] for e in _events(publisher, "mode_changed")]
    assert details == [{"mode": "normal", "profile_version": 1}, {"mode": "event", "profile_version": 1}]
    assert (agent.config.publish_every_s, agent.config.vision_every_s, agent.config.vision_paused) == (30, 60, False)
    _close(agent)


def test_delta_replaces_the_whole_profile_so_a_removed_capture_pauses_vision(tmp_path):
    """El delta no trae claves borradas: `mode_profile` sin `capture_interval_s` deja la visión en pausa."""
    clock = StopClock()
    agent = _agent(tmp_path, clock, RecordingPublisher(clock))
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired("normal")}}))
    assert agent.config.vision_every_s == 300 and not agent.config.vision_paused
    asyncio.run(agent.handle_shadow_delta(json.loads(_delta("maintenance"))))
    assert agent.config.vision_paused and agent.config.mode == "maintenance"
    saved = json.loads((tmp_path / "state" / "config.json").read_text(encoding="utf-8"))
    assert "capture_interval_s" not in saved["mode_profile"]
    _close(agent)
    restarted = _agent(tmp_path, clock, RecordingPublisher(clock))
    assert (restarted.config.mode, restarted.config.vision_paused) == ("maintenance", True)
    _close(restarted)


def test_mode_without_profile_keeps_document_intervals_and_uses_the_mode_template(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    desired = _desired("normal")
    del desired["mode_profile"]
    asyncio.run(agent.handle_shadow_get({"state": {"desired": desired | {"mode": "maintenance"}}}))
    settle(agent, clock)
    assert (agent.config.mode, agent.config.display_template) == ("maintenance", "maintenance")
    assert agent.config.publish_every_s == desired.get("publishing", {}).get("every_s", 60)
    assert [e["detail"] for e in _events(publisher, "mode_changed")] == [{"mode": "maintenance", "profile_version": 0}]
    _close(agent)


def test_r15_set_mode_asks_for_the_shadow_and_only_from_the_own_topic(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    asyncio.run(agent.handle_shadow_get({"state": {"desired": _desired("normal")}}))
    settle(agent, clock)
    gets = len([t for _, t, _ in publisher.sent if t == f"{SHADOW}/get"])
    asyncio.run(agent.handle_message(COMMANDS.replace(THING, "node-0002"), _command("set_mode", {"mode": "event"})))
    asyncio.run(agent.handle_message("$aws/things/node-0002/shadow/name/config/update/delta", _delta("event")))
    settle(agent, clock)
    assert publisher.of_kind("ack") == [] and agent.config.mode == "normal"  # temas ajenos: ni orden ni modo
    asyncio.run(agent.handle_message(COMMANDS, _command("set_mode", {"mode": "normal"})))
    asyncio.run(agent.handle_message(COMMANDS, _command("set_mode", {"mode": "event"})))
    asyncio.run(agent.handle_message(COMMANDS, _command("set_mode", {"mode": "party"})))
    settle(agent, clock)
    finals = [(a["state"], a["code"], a["detail"]) for a in publisher.of_kind("ack") if a["state"] != "received"]
    finals = [f for f in finals if f[0] != "executing"]
    assert finals[0] == ("succeeded", None, "El modo pedido ya está aplicado")
    assert finals[1][0] == "succeeded" and "Modo pedido" in finals[1][2]
    assert finals[2][:2] == ("failed", "invalid_command")
    assert len([t for _, t, _ in publisher.sent if t == f"{SHADOW}/get"]) == gets + 1
    ack_schema = validators(("ack",))["ack"]
    assert all(not list(ack_schema.iter_errors(a)) for a in publisher.of_kind("ack"))
    _close(agent)


@pytest.mark.parametrize(
    ("field", "value"),
    [
        ("min_confidence", 0.01),
        ("min_confidence", "0.5"),
        ("nms_iou", 0.95),
        ("input_size", 300),
        ("input_size", "320"),
        ("min_box_px", 3),
        ("min_box_px", 4.5),
        ("max_detections", 301),
        ("light_min_lux_proxy", -1),
        ("smoothing_window", 11),
        ("snapshot", "on"),
    ],
)
def test_vision_numeric_fields_are_rejected_like_the_schema(tmp_path, field, value):
    from spazia_node.node_config import validate_node_config

    schema = validators(("node-config",))["node-config"]
    doc = _desired("normal")
    doc["vision"] = {**doc.get("vision", {}), field: value}
    assert list(schema.iter_errors(doc))
    assert validate_node_config(doc) is not None
    doc["vision"][field] = {"min_confidence": 0.5, "nms_iou": 0.45, "input_size": 416, "snapshot": {}}.get(field, 10)
    assert not list(schema.iter_errors(doc)) and validate_node_config(doc) is None
