"""Registros de la sesión de mantenimiento (FE-62, SPEC-030 R11, SD-14): origen, enmascarado y tope de 8 KiB.

Las claves y secretos de prueba se arman por partes: no son credenciales y no deben parecerlo en el repositorio.
"""

from __future__ import annotations

import asyncio
import json
import logging
from datetime import timedelta

import pytest
from sim import START, RecordingPublisher, StopClock, validators

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.maintenance import MASK, default_log_source, mask
from spazia_node.queue import OutboxQueue

SCHEMA = validators(("diagnostic-result",))["diagnostic-result"]
SECRET = "Zq7" + "-valor-reservado-9"
KEY_ID = "AKIA" + "IOSFODNN7EXAMPLE"
BODY = ["MIIEowIBAAKCAQEA" + "x7Qk" * 12, "b3BlbnNzaC1rZXkt" + "Zm9v" * 12, "Qm9keVRhaWw="]
BEGIN = "-----BEGIN " + "RSA PRIVATE KEY-----"
END = "-----END " + "RSA PRIVATE KEY-----"


@pytest.fixture
def agent(tmp_path):
    clock = StopClock()
    ctl = Controllers(
        clock, SimulatedEnvironmentSensor(clock), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource()
    )
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    built = Agent("node-0001", NodeConfig(), ctl, queue, RecordingPublisher(clock), state_dir=tmp_path / "state")
    yield built
    built.commands.close()
    built.queue.close()


def _tail(agent: Agent, *, lines: int = 100, level: str = "warning", service: str = "agent") -> dict:
    params = {"service": service, "lines": lines, "level": level}
    result = asyncio.run(agent.commands.handlers["diag_tail_logs"](params))
    SCHEMA.validate(result)
    return result


def _entries(*messages: str, level: str = "error") -> list[dict]:
    return [{"ts": START + timedelta(seconds=i), "level": level, "message": m} for i, m in enumerate(messages)]


def _messages(agent: Agent, *messages: str, **kwargs) -> list[str]:
    agent.log_source = lambda *_: _entries(*messages)
    return [line["message"] for line in _tail(agent, **kwargs)["data"]["lines"]]


@pytest.mark.parametrize(
    ("text", "secret"),
    [
        (f"conexión password={SECRET} rechazada", SECRET),
        (f"PASSWORD = '{SECRET} con espacios'", "con espacios"),
        (f'{{"db_password": "{SECRET}"}}', SECRET),
        (f"reintento token={SECRET}&n=2", SECRET),
        (f"access_token: {SECRET}", SECRET),
        (f"secret={SECRET}", SECRET),
        (f"api_key={SECRET}", SECRET),
        (f"aws_secret_access_key={SECRET}", SECRET),
        (f"Authorization: Bearer {SECRET}", SECRET),
        (f"'authorization': 'Basic {SECRET}'", SECRET),
        (f"cabecera bearer {SECRET} caducada", SECRET),
        (f"credencial {KEY_ID} sin permiso", KEY_ID),
        (f"mqtt://nodo:{SECRET}@broker.example", SECRET),
        ("jwt eyJ" + "hbGciOiJIUzI1NiJ9.eyJzdWIiOiJub2RlIn0.firma123", "eyJzdWIiOiJub2RlIn0"),
        ("sin ruta a 10.0.12.7", "10.0.12.7"),
        ("sin ruta a 172.16.0.1.", "172.16.0.1"),
        ("sin ruta a 172.31.255.254:8883", "172.31.255.254"),
        ("ip=192.168.1.20", "192.168.1.20"),
        ("enlace local 169.254.10.9", "169.254.10.9"),
        ("interfaz b8:27:eb:12:34:56 caída", "b8:27:eb:12:34:56"),
        ("vecino fe80::ba27:ebff:fe12:3456%wlan0", "ba27:ebff"),
        (f"{BEGIN}\n{BODY[0]}\n{BODY[1]}\n{END}", BODY[0]),
        (f"clave:\n{BEGIN}\n{BODY[0]}\n{BODY[2]}", BODY[2]),
    ],
)
def test_fe62_r11_secrets_and_internal_addresses_are_masked(agent, text, secret):
    assert secret not in mask(text) and MASK in mask(text)
    (message,) = _messages(agent, text)
    assert secret not in message and MASK in message


@pytest.mark.parametrize(
    "text",
    [
        "Reintento 3 de la publicación tras 10.5 s",
        "versión 1.10.0.1-rc en la ruta pública 8.8.8.8",
        "fuera del rango privado: 172.32.0.1 y 11.0.0.1 y 110.1.2.3",
        "Sensor sin respuesta a las 12:30:45",
        "Certificado y token próximos a vencer",
    ],
)
def test_fe62_ordinary_messages_are_not_altered(agent, text):
    assert _messages(agent, text) == [text]


@pytest.mark.parametrize(
    "block",
    [
        [f"clave leída {BEGIN}", *BODY, f"{END} fin"],
        [BEGIN, "Proc-Type: 4,ENCRYPTED", *BODY, END],
        [BEGIN, *BODY],  # sin cierre
        [*BODY, END],  # el encabezado quedó fuera del registro
        BODY[:2],  # solo el cuerpo
    ],
    ids=["completo", "cifrado", "sin-cierre", "sin-inicio", "solo-cuerpo"],
)
def test_fe62_private_key_split_across_log_lines_is_masked(agent, block):
    messages = _messages(agent, *block)
    assert messages and not any(part in " ".join(messages) for part in [*BODY, "ENCRYPTED"] if part in block[1:])
    assert not any(part in message for message in messages for part in BODY)


def test_fe62_masking_happens_before_filtering_slicing_and_cutting(agent):
    agent.log_source = lambda *_: [
        *_entries(BEGIN, level="warning"),  # el nivel pedido deja fuera el encabezado
        {"ts": START + timedelta(seconds=5), "level": "error", "message": "Zm9vYmFy"},
    ]
    assert [line["message"] for line in _tail(agent, level="error")["data"]["lines"]] == [MASK]
    result = _messages(agent, "x" * 225 + f" token={SECRET}")
    assert SECRET[:4] not in result[0] and len(result[0]) <= 240


def test_fe62_only_the_requested_level_and_the_newest_lines_are_returned(agent):
    levels = ["info", "debug", "warning", "ERROR", "critical", "warn"]
    source = [{**entry, "level": level} for entry, level in zip(_entries(*levels), levels, strict=True)]
    agent.log_source = lambda *_: list(reversed(source))
    assert [line["message"] for line in _tail(agent)["data"]["lines"]] == ["warning", "ERROR", "critical", "warn"]
    assert [line["message"] for line in _tail(agent, level="error")["data"]["lines"]] == ["ERROR", "critical"]
    newest = _tail(agent, lines=2)
    assert [line["message"] for line in newest["data"]["lines"]] == ["critical", "warn"]
    assert newest["truncated"] is False


def test_fe62_result_fits_in_8_kib_dropping_the_oldest_lines(agent):
    agent.log_source = lambda *_: _entries(*[f"{i:03d} " + "ñ" * 300 for i in range(100)])
    result = _tail(agent)
    lines = result["data"]["lines"]
    assert result["truncated"] is True and 0 < len(lines) < 100
    assert lines[-1]["message"].startswith("099") and all(len(line["message"]) <= 240 for line in lines)
    for options in ({}, {"separators": (",", ":")}):
        assert len(json.dumps(result, ensure_ascii=False, **options).encode("utf-8")) <= 8192


def test_fe62_a_cut_message_marks_the_result_as_truncated(agent):
    agent.log_source = lambda *_: _entries("aviso " + "y" * 235)
    assert _tail(agent)["truncated"] is True
    assert _messages(agent, "control\x00 y byte suelto \udcff") == ["control  y byte suelto ?"]


def test_fe62_log_source_is_assignable_and_read_when_the_command_runs(agent):
    asked: list[tuple] = []
    assert agent.log_source is default_log_source
    agent.log_source = lambda *args: asked.append(args) or []
    assert _tail(agent, lines=7, level="error", service="time_sync")["data"] == {
        "service": "time_sync",
        "level": "error",
        "lines": [],
    }
    assert asked == [("time_sync", 7, "error")]


def test_fe62_default_source_reads_the_agent_log_without_journalctl(agent):
    logging.getLogger("spazia_node.transport.prueba").warning("corte del enlace token=%s", SECRET)
    logging.getLogger("spazia_node.sensor").error("sensor de prueba sin respuesta")
    logging.getLogger("spazia_node.sensor").info("detalle que no es aviso")
    everything = [line["message"] for line in _tail(agent)["data"]["lines"]]
    assert everything[-2:] == [f"corte del enlace token={MASK}", "sensor de prueba sin respuesta"]
    errors = _tail(agent, level="error", lines=1)["data"]["lines"]
    assert errors[0]["message"] == "sensor de prueba sin respuesta" and errors[0]["level"] == "error"
    broker = [line["message"] for line in _tail(agent, service="broker_client")["data"]["lines"]]
    assert broker[-1] == f"corte del enlace token={MASK}" and "sensor de prueba sin respuesta" not in broker


def test_fe62_a_failing_log_source_never_leaks_its_error(agent):
    secret = "Kp3" + "-otra-reservada"  # propio de esta prueba: nadie más lo escribe en el registro

    def broken(*_args):
        raise RuntimeError(f"password={secret}")

    agent.log_source = broken
    clock = agent.ctl.clock
    command = {
        "v": 1,
        "command_id": "0193a5d3-0000-7000-a000-000000000099",
        "type": "diag_tail_logs",
        "issued_at": "2026-01-05T12:00:00Z",
        "expires_at": "2026-01-05T12:01:00Z",
        "attempt": 1,
        "params": {
            "session_id": "0193a5d1-0000-7000-a000-000000000002",
            "session_expires_at": "2026-01-05T12:30:00Z",
            "service": "agent",
            "lines": 5,
            "level": "error",
        },
    }

    async def run() -> None:
        await agent.commands.handle(json.dumps(command).encode("utf-8"))
        for _ in range(20):
            await clock.sleep(0.25)
            await agent.pump()

    asyncio.run(run())
    final = agent.publisher.of_kind("ack")[-1]
    assert (final["state"], final["code"]) == ("failed", "execution_error") and "result" not in final
    assert secret not in json.dumps(agent.publisher.of_kind("ack"))
    logged = default_log_source("agent", 100, "warning")
    assert logged and not any(secret in e["message"] or "password" in e["message"] for e in logged)
