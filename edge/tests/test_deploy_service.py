"""Despliegue firmado dentro del servicio del nodo (SPEC-023, D-07): enlace de Jobs, bloqueo de órdenes durante la
actualización, versión del modelo informada, clave pública y unidad systemd.
"""

from __future__ import annotations

import asyncio
import json
from datetime import timedelta
from pathlib import Path

import pytest
from sim import START, RecordingPublisher, StopClock, validators

from spazia_node import service
from spazia_node.commands import CommandRunner
from spazia_node.config import NodeConfig
from spazia_node.deploy import engine as engine_module
from spazia_node.deploy.jobs import job_topics
from spazia_node.deploy.pv14 import Bench
from spazia_node.deploy.state import ARTIFACTS_DIR
from spazia_node.envelope import UuidV7Generator, utc_iso
from spazia_node.hal.simulated import SimulatedClock
from spazia_node.signing import load_public_key
from spazia_node.signing.keys import KEY_ENV
from spazia_node.transport import FakeTransport

THING = "node-0001"
UNIT = Path(__file__).parents[1] / "deploy" / "spazia-node.service"


def run(tmp_path, scenario):
    async def go():
        bench = Bench(tmp_path, RecordingPublisher(SimulatedClock(START)))
        try:
            await bench.step()
            return await scenario(bench)
        finally:
            bench.node.close()

    return asyncio.run(go())


def command(kind: str, at, **params) -> bytes:
    cmd = {"v": 1, "command_id": UuidV7Generator().next(at), "type": kind, "attempt": 1}
    cmd |= {"issued_at": utc_iso(at), "expires_at": utc_iso(at + timedelta(seconds=300))}
    return json.dumps(cmd | {"params": params}).encode()


def test_service_subscribes_to_jobs_asks_for_work_and_leaves_no_task_behind(tmp_path, monkeypatch):
    monkeypatch.setattr(service, "notify", lambda _message: None)
    transport = FakeTransport()
    clock = StopClock(end=START + timedelta(minutes=10))

    def hook(c: StopClock) -> None:
        if not hook.sent and transport.connected and (c.now() - START).total_seconds() >= 60:
            hook.sent = True
            payload = command("restart_service", c.now(), service="agent")
            asyncio.ensure_future(transport.deliver(f"tesis-spazia/dev/v1/{THING}/commands", payload))

    hook.sent = False
    clock.hook = hook
    settings = {"thing_name": THING, "endpoint": "example-ats.iot", "env": "dev", "state_dir": str(tmp_path)}

    async def go():
        ctl = service.build_controllers(NodeConfig(), tmp_path, clock)
        code = await service.serve(settings, transport, ctl)
        await asyncio.sleep(0)
        return code, [t for t in asyncio.all_tasks() if t is not asyncio.current_task() and not t.done()]

    code, leftover = asyncio.run(go())
    assert code == service.EXIT_RESTART
    assert set(job_topics(THING)) <= {topic for topic, _ in transport.subscriptions}
    assert f"$aws/things/{THING}/jobs/start-next" in [t for t, _, _ in transport.published]
    assert not [t for t in leftover if "Deployment" in repr(t) or "DeployEngine" in repr(t)]


def test_closing_cancels_a_download_in_progress(tmp_path):
    async def scenario(bench):
        started = asyncio.Event()

        async def hangs(*_args):
            started.set()
            await asyncio.Event().wait()

        bench.deployment.engine.ports.fetch = hangs
        bench.jobs.add("a", *bench.model("1.0.0", 1))
        await asyncio.wait_for(started.wait(), 10)
        tasks = list(bench.deployment._tasks)
        await asyncio.wait_for(bench.deployment.close(), 10)
        return [t.cancelled() for t in tasks], bench.jobs.jobs["a"]["status"]

    assert run(tmp_path, scenario) == ([True], "IN_PROGRESS")


def test_d07_only_screen_orders_are_accepted_during_an_update(tmp_path):
    async def scenario(bench):
        agent = bench.node.agent

        async def send(kind: str, **params):
            await agent.handle_command(command(kind, agent.ctl.clock.now(), **params))
            await agent.flush()
            return bench.recorder.bodies("ack")[-1]

        bench.jobs.add("a", *bench.model("1.0.0", 1))
        await bench.jobs.settle(bench.deployment)  # conmutado: falta resolver la salud
        during = [
            await send("play_sound", pattern="short", repetitions=1),
            await send("restart_service", service="agent"),
            await send("sync_time"),
            await send("display_message", text="Aviso", severity="info", ttl_s=60),
            await send("clear_display"),
        ]
        await bench.reboot()
        return during, await send("play_sound", pattern="short", repetitions=1)

    during, after = run(tmp_path, scenario)
    assert [(a["state"], a["code"]) for a in during] == [("failed", "busy")] * 3 + [("succeeded", None)] * 2
    assert after["state"] == "succeeded"


def test_d07_order_waiting_its_turn_is_rejected_if_the_update_starts_meanwhile(tmp_path):
    clock = SimulatedClock(START)
    acks: list[dict] = []
    updating = [False]

    async def go():
        release = asyncio.Event()

        async def sink(body):
            acks.append(body)

        async def slow(_params):
            await release.wait()

        async def quick(_params):
            return None

        runner = CommandRunner(clock, sink, {"flush_queue": slow, "play_sound": quick}, None)
        runner.updating = lambda: updating[0]
        first = asyncio.ensure_future(runner.handle(command("flush_queue", START)))
        await asyncio.sleep(0)
        second = asyncio.ensure_future(runner.handle(command("play_sound", START, pattern="short", repetitions=1)))
        await asyncio.sleep(0)
        updating[0] = True
        release.set()
        await asyncio.gather(first, second)
        runner.close()

    asyncio.run(go())
    assert [a["state"] for a in acks if a["command_id"] == acks[-1]["command_id"]] == ["received", "failed"]
    assert acks[-1]["code"] == "busy"


def test_model_version_follows_the_deployment_state(tmp_path):
    contracts = validators(("occupancy", "heartbeat"))

    def reported(bench) -> str:
        return bench.node.agent._occupancy_entry()[0]["model_version"]

    async def scenario(bench):
        factory = reported(bench)
        await bench.run_job("a", *bench.model("2.0.0-rc.1+b5", 1))
        installed = reported(bench), bench.node.agent._heartbeat_body(0)["model_version"]
        await bench.run_job("b", *bench.model("3.0.0", 2, broken=True))  # sin conteo: vuelve a la anterior
        reverted = reported(bench)
        await bench.node.agent.flush()
        for kind, validator in contracts.items():
            for message in bench.recorder.bodies(kind):
                validator.validate(message)
        return factory, installed, reverted

    factory, installed, reverted = run(tmp_path, scenario)
    assert factory == "people@1.0.0"
    assert installed == ("people@2.0.0", "people@2.0.0")
    assert reverted == "people@2.0.0"


def test_without_a_public_key_every_artifact_is_rejected_and_the_variable_provides_it(tmp_path, monkeypatch):
    async def scenario(bench):
        ports = bench.deployment.engine.ports
        ports.key_path = None
        monkeypatch.setenv(KEY_ENV, str(tmp_path / "no-existe"))
        refused = dict(await bench.run_job("a", *bench.model("1.0.0", 1)))
        downloads = bench.jobs.downloads
        monkeypatch.setenv(KEY_ENV, str(bench.key_path))
        bench.deployment.engine.ports.key_path = None
        accepted = await bench.run_job("b", *bench.model("1.0.0", 1))
        return refused, downloads, accepted["status"]

    refused, downloads, accepted = run(tmp_path, scenario)
    assert (refused["status"], refused["details"]["code"], downloads) == ("REJECTED", "signature_invalid", 0)
    assert accepted == "SUCCEEDED"


@pytest.mark.parametrize("configured", [False, True])
def test_agent_release_must_keep_a_way_to_verify_signatures(tmp_path, monkeypatch, configured):
    """Clave dentro del paquete (sin variable): una versión que no la trae no se instala."""
    from spazia_node.deploy.pv14_kit import agent_bundle, job_document, manifest_for

    async def scenario(bench):
        key = load_public_key(bench.key_path)
        monkeypatch.setattr(engine_module, "load_public_key", lambda _path: key)
        monkeypatch.delenv(KEY_ENV, raising=False)
        if configured:
            monkeypatch.setenv(KEY_ENV, str(bench.key_path))
        bench.deployment.engine.ports.key_path = None
        content = agent_bundle("0.2.0")
        manifest = manifest_for(content, "0.2.0", 1, bench.target, "agent")
        bench.jobs.add("a", job_document(bench.signer, manifest, "update_agent"), content)
        await bench.jobs.settle(bench.deployment)
        return bench.jobs.jobs["a"], bench.slots.current_dir("agent")

    job, current = run(tmp_path, scenario)
    if configured:
        assert job["status"] == "IN_PROGRESS" and current is not None
    else:
        assert (job["status"], job["details"]["code"], current) == ("FAILED", "smoke_failed", None)


def test_unit_runs_the_guard_from_the_base_install_and_prefers_the_deployed_agent():
    lines = UNIT.read_text(encoding="utf-8").splitlines()
    pre = next(line for line in lines if line.startswith("ExecStartPre="))
    start = next(line for line in lines if line.startswith("ExecStart="))
    data = "/var/lib/spazia-node"
    assert "-m spazia_node.deploy.guard" in pre and f"--data {data}" in pre and "PYTHONPATH" not in pre
    assert f"PYTHONPATH={data}/{ARTIFACTS_DIR}/agent/current " in start and "-m spazia_node.service" in start
    assert not [line for line in lines if line.startswith("Environment=PYTHONPATH")]
    assert any(KEY_ENV in line for line in lines if line.startswith("#"))
