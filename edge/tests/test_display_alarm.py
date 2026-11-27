"""Pantalla del nodo (FE-117, FE-100, DLT-016, F-02): aviso con vigencia y alarma local con retorno. Frontera S."""

from __future__ import annotations

import asyncio
import json
from datetime import timedelta

from sim import START, RecordingPublisher, StopClock
from test_commands import THING, CountingDisplay, _close, _command

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.simulated import SimulatedBuzzer, SimulatedCountSource, SimulatedEnvironmentSensor
from spazia_node.queue import OutboxQueue


def _node(tmp_path, config: NodeConfig):
    clock = StopClock()
    display, buzzer = CountingDisplay(), SimulatedBuzzer()
    ctl = Controllers(clock, SimulatedEnvironmentSensor(clock), display, buzzer, SimulatedCountSource())
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    agent = Agent(THING, config, ctl, queue, RecordingPublisher(clock), state_dir=tmp_path / "state")
    agent._normal_lines = ["Nodo", "normal"]
    return agent, clock, display, buzzer


def test_fe117_notice_shows_for_its_ttl_then_the_normal_page_returns(tmp_path):
    agent, clock, display, _ = _node(tmp_path, NodeConfig())
    cmd = _command("display_message", {"text": "Cierre 16:00", "severity": "info", "ttl_s": 30})
    asyncio.run(agent.handle_command(json.dumps(cmd).encode()))
    assert display.lines == ["Cierre 16:00"]
    asyncio.run(clock.sleep(29))
    agent._expire_notice(clock.now())
    assert display.lines == ["Cierre 16:00"]  # sigue vigente
    asyncio.run(clock.sleep(2))
    agent._expire_notice(clock.now())
    assert display.lines == ["Nodo", "normal"]
    _close(agent)


def test_fe100_local_alarm_rings_and_returns_to_normal_when_the_alert_closes_on_the_node(tmp_path):
    agent, clock, display, buzzer = _node(tmp_path, NodeConfig(offline_rules=[{"var": "uv_index", "gte": 8.0}]))
    now = START + timedelta(seconds=10)
    for _ in range(2):
        agent._on_sample({"uv_index": 9.5}, now)
    assert display.lines[0] == "ALERTA" and buzzer.beeps == 3
    for _ in range(2):
        agent._on_sample({"uv_index": 4.0}, now)
    assert display.lines == ["Nodo", "normal"]  # cerrada la alerta, vuelve a la página normal
    _close(agent)


def test_fe100_local_alarm_is_silent_when_the_config_turns_it_off(tmp_path):
    config = NodeConfig(offline_rules=[{"var": "uv_index", "gte": 8.0}], local_display=False, local_sound=False)
    agent, _, display, buzzer = _node(tmp_path, config)
    for _ in range(2):
        agent._on_sample({"uv_index": 9.5}, START)
    assert buzzer.beeps == 0 and not display.shown
    _close(agent)
