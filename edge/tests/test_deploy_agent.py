"""Despliegue sobre el agente emulado (SPEC-023 R9-R12, R18, §3; PV-14, CP-38, INV-12)."""

from __future__ import annotations

import asyncio

import pytest
from sim import START, RecordingPublisher, validators

from spazia_node.deploy.activation import MAX_ATTEMPTS
from spazia_node.deploy.guard import guard
from spazia_node.deploy.pv14 import MAX_COUNT_GAP_S, NODE_ID, Bench, run_pv14
from spazia_node.deploy.pv14_kit import job_document, manifest_for
from spazia_node.deploy.state import DeployState
from spazia_node.hal.simulated import SimulatedClock

REJECTIONS = [
    "signature_invalid",
    "counter_not_monotonic",
    "kind_mismatch",
    "target_mismatch",
    "hash_mismatch",
]


def run(tmp_path, scenario):
    """Corre `scenario(bench)` sobre un nodo emulado recién arrancado."""

    async def go():
        bench = Bench(tmp_path, RecordingPublisher(SimulatedClock(START)))
        try:
            await bench.step()
            return await scenario(bench)
        finally:
            bench.node.close()

    return asyncio.run(go())


def failures(bench) -> list[dict]:
    return [e["detail"] for e in bench.recorder.bodies("event") if e["code"] == "deploy_failed"]


def test_pv14_cases_on_the_emulated_node(tmp_path):
    summary = asyncio.run(run_pv14(tmp_path))
    assert [c for c in summary["cases"] if not c["ok"]] == []
    assert summary["deploy_failed"] == [*REJECTIONS, "rollback_not_previous", "rolled_back"]
    assert summary["minutes_without_count"] == 0
    assert summary["max_count_gap_s"] <= MAX_COUNT_GAP_S
    assert summary["ok"]


def test_failure_events_and_job_details_follow_the_contract(tmp_path):
    event = validators(("event",))["event"]

    async def scenario(bench):
        document, content = bench.model("1.0.0", 1)
        job = await bench.run_job("alterado", document, content + b"x")
        await bench.node.agent.flush()
        for message in bench.recorder.bodies("event"):
            event.validate(message)
        return job, failures(bench)[0]

    job, detail = run(tmp_path, scenario)
    assert job["details"] == {"code": "hash_mismatch", "version": "1.0.0", "counter": "1"}
    assert (detail["operation"], detail["name"], detail["counter"]) == ("deploy_model", "people", 1)
    assert "https://" not in str(detail)


def test_rejected_artifact_is_not_downloaded_nor_installed(tmp_path):
    async def scenario(bench):
        document, content = bench.model("1.0.0", 1)
        document["artifact"]["target"] = "env:prod"
        await bench.run_job("ajeno", document, content)
        return bench.jobs.downloads, bench.slots.current_dir("model"), bench.restarts

    assert run(tmp_path, scenario) == (0, None, 0)


def test_url_is_requested_again_three_times_before_giving_up(tmp_path):
    async def scenario(bench):
        recovered = await bench.run_job("a", *bench.model("1.0.0", 1), expired_urls=3)
        first = bench.jobs.downloads
        failed = await bench.run_job("b", *bench.model("1.1.0", 2), expired_urls=99)
        return recovered["status"], first, failed, bench.jobs.downloads - first, bench.active()

    status, first, failed, second, active = run(tmp_path, scenario)
    assert (status, first) == ("SUCCEEDED", 4)
    assert (failed["status"], failed["details"]["code"], second, active) == ("FAILED", "download_failed", 4, "1.0.0")


def test_model_that_never_counts_returns_to_the_factory_version(tmp_path):
    async def scenario(bench):
        before = bench.node.agent.ctl.clock.now()
        job = await bench.run_job("roto", *bench.model("1.0.0", 1, broken=True))
        waited = (bench.node.agent.ctl.clock.now() - before).total_seconds()
        state = bench.deployment.engine.state
        return job, waited, bench.slots.current_dir("model"), state["highest_counter"]["model"], bench.counts()

    job, waited, current, highest, counts = run(tmp_path, scenario)
    assert (job["status"], job["details"]["code"]) == ("FAILED", "rolled_back")
    assert 120 <= waited < 240  # plazo de salud más el minuto siguiente del nodo
    assert current is None and highest == 0 and counts[-1]["count"] is not None


def test_a_job_delivered_again_repeats_its_result_without_running(tmp_path):
    async def scenario(bench):
        document, content = bench.model("1.0.0", 1)
        await bench.run_job("uno", document, content)
        bench.jobs.jobs["uno"]["status"] = "IN_PROGRESS"  # el informe se perdió
        await bench.jobs.publish(f"{bench.jobs.base}/start-next", {})
        await bench.jobs.settle(bench.deployment)
        return bench.jobs.jobs["uno"], bench.jobs.downloads, bench.restarts

    job, downloads, restarts = run(tmp_path, scenario)
    assert (job["status"], downloads, restarts) == ("SUCCEEDED", 1, 1)


def test_result_is_reported_after_the_link_returns(tmp_path):
    async def scenario(bench):
        bench.jobs.add("uno", *bench.model("1.0.0", 1))
        await bench.jobs.settle(bench.deployment)
        bench.jobs.connected = False
        await bench.reboot()
        offline = bench.jobs.jobs["uno"]["status"]
        bench.jobs.connected = True
        await bench.deployment.engine.outcomes.flush()
        return offline, bench.jobs.jobs["uno"]["status"]

    assert run(tmp_path, scenario) == ("IN_PROGRESS", "SUCCEEDED")


def test_damaged_state_rejects_every_artifact(tmp_path):
    async def scenario(bench):
        state = bench.deployment.engine.state
        state.path.parent.mkdir(parents=True, exist_ok=True)
        state.path.write_text("{", encoding="utf-8")
        bench.boot()
        return await bench.run_job("uno", *bench.model("1.0.0", 1))

    job = run(tmp_path, scenario)
    assert (job["status"], job["details"]["code"]) == ("REJECTED", "counter_not_monotonic")


def test_rollback_with_altered_stored_package_is_rejected(tmp_path):
    async def scenario(bench):
        first, content = bench.model("1.0.0", 1)
        await bench.run_job("a", first, content)
        await bench.run_job("b", *bench.model("1.1.0", 2))
        previous = bench.deployment.engine.state["previous"]["model"]["slot"]
        bench.slots.archive("model", previous).write_bytes(b"otro")
        job = await bench.run_job("c", {**first, "operation": "rollback_model"}, content)
        return job, bench.active()

    job, active = run(tmp_path, scenario)
    assert (job["status"], job["details"]["code"], active) == ("REJECTED", "hash_mismatch", "1.1.0")


def test_guard_returns_to_the_previous_version_when_the_new_one_never_boots(tmp_path):
    async def scenario(bench):
        await bench.run_job("a", *bench.model("1.0.0", 1))
        good = bench.slots.current_slot("model")
        bench.jobs.add("b", *bench.model("1.1.0", 2))
        await bench.jobs.settle(bench.deployment)
        results = [guard(bench.data_dir) for _ in range(MAX_ATTEMPTS + 1)]
        reverted = bench.slots.current_slot("model") == good
        await bench.reboot()
        return results, reverted, bench.jobs.jobs["b"], bench.active(), guard(bench.data_dir)

    results, reverted, job, active, again = run(tmp_path, scenario)
    assert results == [False] * MAX_ATTEMPTS + [True]
    assert reverted and (job["status"], job["details"]["code"], active) == ("FAILED", "rolled_back", "1.0.0")
    assert again is False


def test_power_cut_between_saving_and_switching_is_resumed(tmp_path):
    async def scenario(bench):
        bench.jobs.add("a", *bench.model("1.0.0", 1))
        await bench.jobs.settle(bench.deployment)
        state = DeployState(bench.deployment.engine.state.path.parent)
        state["pending"]["switched"] = False
        state.save()
        bench.slots.switch("model", None)
        await bench.reboot()  # conmuta y pide reinicio
        await bench.reboot()
        return bench.jobs.jobs["a"]["status"], bench.active()

    assert run(tmp_path, scenario) == ("SUCCEEDED", "1.0.0")


def test_service_loop_asks_for_jobs_and_installs_one(tmp_path):
    """El bucle propio pide el trabajo al conectar, sin aviso, y termina al pedir reinicio."""

    async def scenario(bench):
        bench.jobs.jobs["a"] = dict(zip(("document", "content"), bench.model("1.0.0", 1), strict=True))
        bench.jobs.jobs["a"] |= {"expired": 0, "status": "QUEUED", "details": {}}
        loop = asyncio.ensure_future(bench.deployment.run())
        await asyncio.wait_for(loop, 30)
        await bench.jobs.settle(bench.deployment)
        return bench.node.agent.restart_requested, bench.jobs.jobs["a"]["status"], bench.jobs.extra_topics

    restart, status, topics = run(tmp_path, scenario)
    assert (restart, status) == (True, "IN_PROGRESS")
    assert f"$aws/things/{NODE_ID}/jobs/notify-next" in topics and len(topics) == 3


@pytest.mark.parametrize("topic", ["notify-next", "start-next/accepted", "x/get/accepted"])
def test_malformed_or_foreign_job_messages_are_ignored(tmp_path, topic):
    async def scenario(bench):
        agent = bench.node.agent
        for payload in (b"{", b"[]", b'{"execution": {"jobId": "../x"}}', b"{}"):
            await agent.handle_message(f"{bench.jobs.base}/{topic}", payload)
        await agent.handle_message(f"$aws/things/otro/jobs/{topic}", b'{"execution": {"jobId": "a"}}')
        return bench.deployment._tasks

    assert not run(tmp_path, scenario)


def test_unsigned_document_is_rejected_with_its_own_code(tmp_path):
    async def scenario(bench):
        document, content = bench.model("1.0.0", 1)
        del document["artifact"]["manifest"]
        return await bench.run_job("a", document, content)

    job = run(tmp_path, scenario)
    assert (job["status"], job["details"]["code"]) == ("REJECTED", "unsigned_manifest")


def test_agent_package_that_fails_its_smoke_test_leaves_the_node_as_it_was(tmp_path):
    async def scenario(bench):
        content = bench.model("1.0.0", 1)[1]  # un modelo servido como paquete de agente
        manifest = manifest_for(content, "0.2.0", 1, bench.target, "agent")
        job = await bench.run_job("a", job_document(bench.signer, manifest, "update_agent"), content)
        return job, bench.slots.current_dir("agent"), bench.restarts

    job, current, restarts = run(tmp_path, scenario)
    assert (job["status"], job["details"]["code"], current, restarts) == ("FAILED", "smoke_failed", None, 0)
