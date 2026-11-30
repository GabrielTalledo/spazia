"""Tipo de aviso en la pantalla (CAMBIO-017, command.v1): `style` opcional, validado y llevado hasta la pantalla."""

from __future__ import annotations

import asyncio
import json
from datetime import timedelta

import pytest
from sim import START
from test_commands import _close, _command
from test_display_alarm import _node

from spazia_node.command_rules import DISPLAY_STYLES, check_command
from spazia_node.config import NodeConfig
from spazia_node.hal.base import mark_lines
from spazia_node.hal.simulated import SimulatedDisplay


def _message(**extra) -> dict:
    return _command("display_message", {"text": "Cierre 16:00", "severity": "info", "ttl_s": 30, **extra})


@pytest.mark.parametrize("style", DISPLAY_STYLES)
def test_style_from_the_contract_enum_is_accepted(style):
    assert check_command(_message(style=style)) is None


@pytest.mark.parametrize("style", ["danger", "", None, 3, "ALERT"])
def test_style_outside_the_enum_is_rejected(style):
    assert check_command(_message(style=style)) == "parámetros inválidos para display_message"


def test_order_without_style_is_still_accepted():
    assert check_command(_message()) is None


@pytest.mark.parametrize(
    ("extra", "expected"),
    [
        ({"style": "announcement"}, "announcement"),
        ({"style": "caution", "severity": "critical"}, "caution"),  # el tipo explícito manda sobre la severidad
        ({"severity": "info"}, "info"),
        ({"severity": "warning"}, "warning"),
        ({"severity": "critical"}, "alert"),
    ],
)
def test_notice_style_reaches_the_simulated_display(tmp_path, extra, expected):
    agent, clock, display, _ = _node(tmp_path, NodeConfig())
    asyncio.run(agent.handle_command(json.dumps(_message(**extra)).encode()))
    assert display.lines == ["Cierre 16:00"] and display.style == expected
    asyncio.run(clock.sleep(31))
    agent._expire_notice(clock.now())
    assert display.lines == ["Nodo", "normal"] and display.style is None  # la página normal no lleva tipo
    _close(agent)


def test_local_alarm_is_shown_with_the_alert_style(tmp_path):
    agent, _, display, _ = _node(tmp_path, NodeConfig(offline_rules=[{"var": "uv_index", "gte": 8.0}]))
    for _ in range(2):
        agent._on_sample({"uv_index": 9.5}, START + timedelta(seconds=10))
    assert display.lines[0] == "ALERTA" and display.style == "alert"
    _close(agent)


def test_display_keeps_the_old_call_without_style():
    display = SimulatedDisplay()
    display.show(["Hola"])
    assert display.lines == ["Hola"] and display.style is None


def test_text_display_marks_the_first_line_by_type():
    assert mark_lines(["Cierre", "16:00"], "alert") == ["!!! Cierre", "16:00"]
    assert mark_lines(["Cierre"], None) == ["Cierre"]
    assert len({mark_lines(["x"], style)[0] for style in DISPLAY_STYLES}) == len(DISPLAY_STYLES)
