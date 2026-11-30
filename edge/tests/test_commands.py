"""Pruebas de órdenes del nodo (R32, INV-08, D-07 L918). Frontera S: controladores simulados y reloj simulado."""

from __future__ import annotations

import asyncio
import json
from datetime import timedelta
from pathlib import Path

import pytest
from sim import START, RecordingPublisher, StopClock, contract_examples, settle, validators

from spazia_node.agent import Agent, Controllers
from spazia_node.commands import CommandLog, check_command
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
TEXT = "Cierre por mantenimiento 16:00"


class CountingDisplay(SimulatedDisplay):
    def __init__(self) -> None:
        super().__init__()
        self.shown: list[list[str]] = []

    def show(self, lines: list[str], style: str | None = None) -> None:
        super().show(lines, style)
        self.shown.append(list(lines))


def _agent(tmp_path: Path, clock: StopClock, publisher: RecordingPublisher, display: CountingDisplay) -> Agent:
    ctl = Controllers(clock, SimulatedEnvironmentSensor(clock), display, SimulatedBuzzer(), SimulatedCountSource())
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    return Agent(THING, NodeConfig(), ctl, queue, publisher, state_dir=tmp_path / "state")


def _close(agent: Agent) -> None:
    agent.commands.close()
    agent.queue.close()


def _command(kind: str, params: dict, *, cid: str | None = None, attempt: int = 1, valid_s: int = 60) -> dict:
    cid = cid or UuidV7Generator().next(START)
    issued = START
    return {
        "v": 1,
        "command_id": cid,
        "type": kind,
        "issued_at": utc_iso(issued),
        "expires_at": utc_iso(issued + timedelta(seconds=valid_s)),
        "attempt": attempt,
        "params": params,
    }


def _raw(cmd: dict) -> bytes:
    return json.dumps(cmd).encode("utf-8")


def _acks(publisher: RecordingPublisher) -> list[dict]:
    return publisher.of_kind("ack")


def _display(text: str = TEXT) -> dict:
    return {"text": text, "severity": "info", "ttl_s": 600}


def test_r32_same_command_three_times_with_restart_runs_once_and_acks_each_time(tmp_path):
    clock, publisher, display = StopClock(), RecordingPublisher(StopClock()), CountingDisplay()
    schema = validators()["ack"]
    cmd = _command("display_message", _display())
    for attempt in (1, 2, 3):
        agent = _agent(tmp_path, clock, publisher, display)
        asyncio.run(agent.handle_command(_raw({**cmd, "attempt": attempt})))
        settle(agent, clock)
        _close(agent)
        asyncio.run(clock.sleep(5))
    acks = _acks(publisher)
    assert display.shown.count([TEXT]) == 1
    assert [a["state"] for a in acks] == ["received", "executing", "succeeded", "succeeded", "succeeded"]
    assert [a["attempt"] for a in acks if a["state"] == "succeeded"] == [1, 2, 3]
    assert all(not list(schema.iter_errors(a)) for a in acks)
    assert len({a["msg_id"] for a in acks}) == len(acks)


def test_r32_expired_command_is_discarded_with_expired_ack(tmp_path):
    clock = StopClock(start=START + timedelta(seconds=61))
    publisher, display = RecordingPublisher(clock), CountingDisplay()
    agent = _agent(tmp_path, clock, publisher, display)
    asyncio.run(agent.handle_command(_raw(_command("display_message", _display()))))
    settle(agent, clock)
    (ack,) = _acks(publisher)
    assert (ack["state"], ack["code"]) == ("expired", "expired_on_arrival")
    assert not display.shown
    assert not list(validators()["ack"].iter_errors(ack))
    _close(agent)


def test_r32_exclusive_command_while_another_runs_fails_busy(tmp_path):
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher, CountingDisplay())
    release = asyncio.Event()

    async def slow_flush(_params: dict) -> str:
        await release.wait()
        return "vaciado"

    agent.commands.handlers["flush_queue"] = slow_flush

    async def scenario() -> None:
        first = asyncio.create_task(agent.handle_command(_raw(_command("flush_queue", {}, valid_s=300))))
        await asyncio.sleep(0.01)
        await agent.handle_command(_raw(_command("restart_service", {"service": "agent"}, valid_s=300)))
        release.set()
        await first

    asyncio.run(scenario())
    settle(agent, clock)
    by_state = [(a["state"], a["code"]) for a in _acks(publisher)]
    assert ("failed", "busy") in by_state
    assert by_state[-1] == ("succeeded", None)
    assert not agent.restart_requested
    _close(agent)


def test_r32_queued_command_that_expires_while_waiting_never_runs(tmp_path):
    clock = StopClock()
    publisher, display = RecordingPublisher(clock), CountingDisplay()
    agent = _agent(tmp_path, clock, publisher, display)
    release = asyncio.Event()
    original = agent.commands.handlers["display_message"]

    async def slow_display(params: dict) -> None:
        await release.wait()
        return await original(params)

    agent.commands.handlers["display_message"] = slow_display

    async def scenario() -> None:
        first = asyncio.create_task(agent.handle_command(_raw(_command("display_message", _display("uno")))))
        await asyncio.sleep(0.01)
        second = asyncio.create_task(agent.handle_command(_raw(_command("display_message", _display("dos")))))
        await asyncio.sleep(0.01)
        await clock.sleep(90)
        release.set()
        await asyncio.gather(first, second)

    asyncio.run(scenario())
    settle(agent, clock)
    assert display.shown == [["uno"]]
    assert ("expired", "expired_before_execution") in [(a["state"], a["code"]) for a in _acks(publisher)]
    _close(agent)


def test_r32_command_interrupted_by_a_restart_is_not_repeated(tmp_path):
    clock = StopClock()
    publisher, display = RecordingPublisher(clock), CountingDisplay()
    cmd = _command("display_message", _display())
    (tmp_path / "state").mkdir()
    log = CommandLog(str(tmp_path / "state" / "commands.sqlite"))
    log.put(cmd["command_id"], "executing", None, None, START)
    log.close()
    agent = _agent(tmp_path, clock, publisher, display)
    asyncio.run(agent.handle_command(_raw({**cmd, "attempt": 2})))
    settle(agent, clock)
    assert not display.shown
    assert [(a["state"], a["code"]) for a in _acks(publisher)] == [("failed", "interrupted")]
    _close(agent)


def test_r32_without_valid_time_the_command_is_ignored(tmp_path):
    clock = StopClock()
    clock.synchronized = False
    publisher, display = RecordingPublisher(clock), CountingDisplay()
    agent = _agent(tmp_path, clock, publisher, display)
    asyncio.run(agent.handle_command(_raw(_command("display_message", _display()))))
    assert not display.shown and not publisher.sent
    _close(agent)


class OutsideOnlyClock(StopClock):
    """Reloj que solo avanza fuera de los manejadores: dormir dentro de uno no vuelve nunca (aceptación, F1-08)."""

    async def sleep(self, seconds: float) -> None:
        await asyncio.Event().wait()


def test_r32_r34_handlers_return_at_once_with_empty_bucket_and_a_clock_that_only_moves_outside(tmp_path):
    clock = OutsideOnlyClock()
    publisher, display = RecordingPublisher(clock), CountingDisplay()
    agent = _agent(tmp_path, clock, publisher, display)
    while agent._outbox.bucket.try_take():
        pass
    examples = {name: doc for name, doc, _ in contract_examples("shadow-config")}
    desired = examples["get-accepted-in-sync.json"]["state"]["desired"]  # versión 7

    async def handlers() -> None:
        await agent.handle_command(_raw(_command("display_message", _display())))
        await agent.handle_shadow_get({"state": {"desired": desired}})
        await agent.handle_shadow_delta({"state": {"version": 8, "publishing": {"every_s": 120}}})

    asyncio.run(asyncio.wait_for(handlers(), timeout=2))  # sin ficha y sin reloj, vuelven igual
    assert display.shown == [[TEXT]] and agent.config.publish_every_s == 120
    assert not publisher.sent  # acuses y `reported` quedan pendientes: nada sale sin ficha

    async def outside() -> None:  # el bucle avanza el reloj fuera del manejador y envía con el cubo
        for _ in range(40):
            clock._now += timedelta(seconds=0.25)
            await agent.pump()

    asyncio.run(outside())
    assert [a["state"] for a in _acks(publisher)] == ["received", "executing", "succeeded"]
    reported = [p for _, t, p in publisher.sent if t.endswith("/shadow/name/config/update")]
    assert reported and reported[-1]["state"]["reported"]["config_version"] == 8
    times = [t for t, _, _ in publisher.sent]
    assert all(sum(1 for o in times if timedelta(0) <= o - m < timedelta(seconds=1)) <= 5 for m in times)
    _close(agent)


@pytest.mark.parametrize("field", ["issued_at", "expires_at"])
def test_r32_timestamps_without_timezone_are_rejected_as_invalid_command(tmp_path, field):
    cmd = _command("display_message", _display())
    cmd[field] = cmd[field].removesuffix("Z")  # misma hora sin zona: no se puede comparar con la hora UTC
    assert "zona horaria" in check_command(cmd)
    clock = StopClock()
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher, CountingDisplay())
    asyncio.run(agent.handle_command(_raw(cmd)))
    settle(agent, clock)
    (ack,) = _acks(publisher)
    assert (ack["state"], ack["code"]) == ("failed", "invalid_command")
    _close(agent)
