"""Servicio del nodo (D-06 L818, 03 L2135, R30, R34). Frontera S: doble del transporte y controladores simulados."""

from __future__ import annotations

import asyncio
import json
from datetime import timedelta
from types import SimpleNamespace

from sim import START, StopClock, contract_examples, run_sim

from spazia_node import service
from spazia_node.config import NodeConfig
from spazia_node.envelope import UuidV7Generator, utc_iso
from spazia_node.transport import FakeTransport

THING = "node-0001"


def _settings(tmp_path) -> dict:
    return {"thing_name": THING, "endpoint": "example-ats.iot", "env": "dev", "state_dir": str(tmp_path)}


def _restart_command(at) -> bytes:
    cmd = {"v": 1, "command_id": UuidV7Generator().next(at), "type": "restart_service", "attempt": 1}
    cmd |= {"issued_at": utc_iso(at), "expires_at": utc_iso(at + timedelta(seconds=300))}
    return json.dumps(cmd | {"params": {"service": "agent"}}).encode()


def test_d06_service_waits_for_time_then_connects_reports_and_exits_for_restart(tmp_path, monkeypatch):
    notes: list[str] = []
    monkeypatch.setattr(service, "notify", notes.append)
    transport = FakeTransport()
    clock = StopClock(end=START + timedelta(minutes=10))
    clock.synchronized = False
    desired = next(d for n, d, _ in contract_examples("shadow-config") if n == "get-accepted-in-sync.json")
    shadow = f"$aws/things/{THING}/shadow/name/config"

    def hook(c: StopClock) -> None:
        elapsed = (c.now() - START).total_seconds()
        if not c.synchronized and transport.connect_log:
            hook.early = True  # conectó sin hora válida (03 L2135)
        if elapsed >= 30:
            c.synchronized = True
        if elapsed >= 60 and not hook.sent and transport.connected:
            hook.sent = True
            payload = json.dumps({"state": {"desired": desired["state"]["desired"]}}).encode()
            asyncio.ensure_future(transport.deliver(f"{shadow}/get/accepted", payload))
            asyncio.ensure_future(transport.deliver(f"tesis-spazia/dev/v1/{THING}/commands", _restart_command(c.now())))

    hook.sent = hook.early = False
    clock.hook = hook
    ctl = service.build_controllers(NodeConfig(), tmp_path, clock)
    code = asyncio.run(service.serve(_settings(tmp_path), transport, ctl))
    assert code == service.EXIT_RESTART
    assert notes[0] == "READY=1" and "WATCHDOG=1" in notes and notes[-1] == "STOPPING=1"
    assert all(p.client_id == THING for p in transport.connect_log)
    assert not hook.early and transport.connect_log
    topics = [t for t, _, _ in transport.published]
    assert f"{shadow}/get" in topics and f"{shadow}/update" in topics
    subscribed = {t for t, _ in transport.subscriptions}
    assert {f"{shadow}/get/accepted", f"{shadow}/update/delta"} <= subscribed
    acks = [json.loads(p)["state"] for t, p, _ in transport.published if t.endswith("/ack")]
    assert acks[-1] == "succeeded"


def _watchdog_times(monkeypatch, progress: bool) -> list[float]:
    """Segundos (desde START) en que se avisó WATCHDOG=1 durante 10 min con el agente avanzando o atascado."""
    times: list[float] = []
    clock = StopClock(end=START + timedelta(minutes=10))
    agent = SimpleNamespace(last_tick=clock.now())
    if progress:
        clock.hook = lambda c: setattr(agent, "last_tick", c.now())
    monkeypatch.setattr(service, "notify", lambda m: times.append((clock.now() - START).total_seconds()))
    run_sim(service._supervise(agent, clock))
    return times


def test_d06_watchdog_depends_on_agent_loop_progress(monkeypatch):
    alive = _watchdog_times(monkeypatch, progress=True)
    stuck = _watchdog_times(monkeypatch, progress=False)
    assert alive and alive[-1] >= 590  # el bucle avanza: systemd recibe el latido todo el tiempo
    assert stuck and max(stuck) <= service.STALL_S  # atascado: deja de avisar y systemd reinicia (WatchdogSec)
