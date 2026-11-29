"""SPEC-027 R10 e INV-12: una versión del agente que no arranca o no publica vuelve sola a la anterior (dos
directorios de versión), el nodo sigue publicando y reporta `deploy_failed`. Nodo emulado con Jobs en memoria."""

from __future__ import annotations

import asyncio
from dataclasses import replace

from sim import START, RecordingPublisher, validators

from spazia_node.deploy.activation import MAX_ATTEMPTS
from spazia_node.deploy.guard import guard
from spazia_node.deploy.pv14 import Bench
from spazia_node.deploy.pv14_kit import agent_bundle, job_document, manifest_for
from spazia_node.hal.base import CountSample
from spazia_node.hal.simulated import SimulatedClock


class AgentVersionCounter:
    """Contador que no entrega datos mientras rige la versión `silent` del agente (un agente que no publica)."""

    def __init__(self, inner, bench: Bench, silent: str) -> None:
        self.inner, self.bench, self.silent = inner, bench, silent

    def __getattr__(self, attr: str):
        return getattr(self.inner, attr)

    def capture(self) -> CountSample:
        current = self.bench.slots.current_dir("agent")
        init = current / "spazia_node" / "__init__.py" if current else None
        if init is not None and init.is_file() and self.silent in init.read_text(encoding="utf-8"):
            return CountSample(None, None, None, "error", "device_fault")
        return self.inner.capture()


def run(tmp_path, scenario):
    async def go():
        bench = Bench(tmp_path, RecordingPublisher(SimulatedClock(START)))
        try:
            await bench.step()
            return await scenario(bench)
        finally:
            bench.node.close()

    return asyncio.run(go())


def update(bench: Bench, version: str, counter: int) -> tuple[dict, bytes]:
    content = agent_bundle(version)
    manifest = manifest_for(content, version, counter, bench.target, "agent")
    return job_document(bench.signer, manifest, "update_agent"), content


async def published_after(bench: Bench, minutes: int) -> set[str]:
    """Tipos publicados durante los minutos siguientes: el nodo nunca queda sin publicar (INV-12)."""
    mark = len(bench.recorder.sent)
    for _ in range(minutes):
        await bench.step()
    await bench.node.agent.flush()
    return {kind for kind, _ in bench.recorder.sent[mark:]}


def rollback_events(bench: Bench) -> list[dict]:
    return [e for e in bench.recorder.bodies("event") if e["code"] == "deploy_failed"]


def test_r10_agent_that_never_boots_returns_to_the_previous_version(tmp_path):
    async def scenario(bench):
        first = await bench.run_job("a", *update(bench, "0.2.0", 1))
        good = bench.slots.current_slot("agent")
        bench.jobs.add("b", *update(bench, "0.3.0", 2))
        await bench.jobs.settle(bench.deployment)
        switched = bench.slots.current_slot("agent")
        boots = [guard(bench.data_dir) for _ in range(MAX_ATTEMPTS + 1)]  # el servicio nuevo nunca llega a arrancar
        await bench.reboot()
        kinds = await published_after(bench, 3)
        return first, good, switched, boots, bench, kinds

    first, good, switched, boots, bench, kinds = run(tmp_path, scenario)
    assert first["status"] == "SUCCEEDED" and switched != good
    assert boots == [False] * MAX_ATTEMPTS + [True]
    assert bench.slots.current_slot("agent") == good and bench.active("agent") == "0.2.0"
    job = bench.jobs.jobs["b"]
    assert (job["status"], job["details"]["code"]) == ("FAILED", "rolled_back")
    (event,) = rollback_events(bench)
    assert event["detail"]["operation"] == "update_agent" and event["detail"]["code"] == "rolled_back"
    assert not list(validators(("event",))["event"].iter_errors(event))
    assert {"readings", "occupancy", "heartbeat"} <= kinds


def test_r10_agent_that_boots_but_never_publishes_returns_and_keeps_publishing(tmp_path):
    async def scenario(bench):
        agent = bench.node.agent
        agent.ctl = replace(agent.ctl, counter=AgentVersionCounter(agent.ctl.counter, bench, '"0.3.0"'))
        await bench.run_job("a", *update(bench, "0.2.0", 1))
        good = bench.slots.current_slot("agent")
        job = await bench.run_job("b", *update(bench, "0.3.0", 2))
        kinds = await published_after(bench, 3)
        return job, good, bench, kinds

    job, good, bench, kinds = run(tmp_path, scenario)
    assert (job["status"], job["details"]["code"]) == ("FAILED", "rolled_back")
    assert bench.slots.current_slot("agent") == good and bench.active("agent") == "0.2.0"
    assert [e["detail"]["code"] for e in rollback_events(bench)] == ["rolled_back"]
    assert {"readings", "occupancy", "heartbeat"} <= kinds
    last = bench.recorder.bodies("occupancy")[-1]["counts"][-1]
    assert last["count"] is not None  # con la versión anterior vuelve a contar
