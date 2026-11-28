"""Escenario PV-14 reproducible sobre un nodo emulado (SPEC-023 §3, §4; CP-38, INV-12): el agente y el despliegue
reales; Jobs, descarga y detector son dobles en memoria y las claves, efímeras.

Uso: python -m spazia_node.deploy.pv14 --out out/
"""

from __future__ import annotations

import argparse
import asyncio
import json
import tempfile
from dataclasses import replace
from datetime import UTC, datetime
from pathlib import Path

from ..emulator.faults import FaultPlan
from ..emulator.node import EmulatedNode
from ..emulator.scenarios import ScenarioState
from ..hal.base import CountSample
from ..publisher import FilePublisher, Publisher
from ..transport.emulation import FaultyPublisher
from .pv14_kit import BROKEN_WEIGHTS, MemoryJobs, Signer, agent_bundle, job_document, manifest_for, model_bundle
from .slots import SlotStore
from .state import ARTIFACTS_DIR
from .wiring import attach

NODE_ID = "00000000-0000-4000-8000-000000000014"
START = datetime(2026, 1, 5, 12, 0, tzinfo=UTC)  # dentro del horario activo
MAX_COUNT_GAP_S = 180  # PV-14: los conteos no se interrumpen más de 2 ciclos de 60 s


class Recorder(Publisher):
    def __init__(self, inner: Publisher) -> None:
        self.inner = inner
        self.sent: list[tuple[str, dict]] = []

    async def publish(self, topic: str, payload: dict) -> bool:
        self.sent.append((topic.rsplit("/", 1)[1], payload))
        return await self.inner.publish(topic, payload)

    def bodies(self, kind: str) -> list[dict]:
        return [payload for name, payload in self.sent if name == kind]


class ModelCounter:
    """Contador que depende del modelo vigente: con pesos dañados no hay dato, como un detector que no carga."""

    def __init__(self, inner, slots: SlotStore) -> None:
        self.inner = inner
        self.slots = slots

    def __getattr__(self, attr: str):
        return getattr(self.inner, attr)

    def capture(self) -> CountSample:
        current = self.slots.current_dir("model")
        if current and (current / "people.bin").read_bytes().startswith(BROKEN_WEIGHTS):
            return CountSample(None, None, None, "error", "device_fault")
        return self.inner.capture()


class Bench:
    """Un nodo emulado con su despliegue; `reboot` reproduce el arranque del servicio tras conmutar."""

    def __init__(self, workdir: Path, publisher: Publisher) -> None:
        self.data_dir = workdir / "node"
        self.signer = Signer()
        self.key_path = self.signer.write_public(workdir / "public.pem")
        self.recorder = Recorder(publisher)
        self.node = EmulatedNode(
            0, NODE_ID, START, 14, FaultPlan([]), ScenarioState("normal_day"), FaultyPublisher(self.recorder),
            baseline_dropouts=False,
        )  # fmt: skip
        agent = self.node.agent
        slots = SlotStore(self.data_dir / ARTIFACTS_DIR)
        agent.ctl = replace(agent.ctl, counter=ModelCounter(agent.ctl.counter, slots))
        self.slots = slots
        self.jobs = MemoryJobs(NODE_ID, agent.handle_message)
        self.target = f"env:{agent.config.env}"
        self.restarts = 0
        self.steps = 0
        self.steps_without_count = 0
        self.boot()

    def boot(self) -> None:
        agent = self.node.agent
        agent.restart_requested = False
        agent._routes = []  # proceso nuevo: las rutas del anterior desaparecen
        self.jobs.extra_topics = ()
        self.deployment = attach(agent, self.jobs, self.data_dir, key_path=self.key_path, fetch=self.jobs.fetch)

    async def reboot(self) -> None:
        self.restarts += 1
        self.boot()
        await self.deployment.engine.resume()
        await self.jobs.settle(self.deployment)
        await self.node.agent.flush()

    def counts(self) -> list[dict]:
        entries = [e for body in self.recorder.bodies("occupancy") for e in body["counts"]]
        return [e for e in entries if e["count"] is not None]

    async def step(self) -> None:
        before = len(self.counts())
        await self.node.step()
        self.steps += 1
        self.steps_without_count += len(self.counts()) == before

    async def run_job(self, job_id: str, document: dict, content: bytes, expired_urls: int = 0) -> dict:
        self.jobs.add(job_id, document, content, expired_urls)
        await self.jobs.settle(self.deployment)
        while self.node.agent.restart_requested:
            await self.reboot()
        await self.step()
        return self.jobs.jobs[job_id]

    def model(self, version: str, counter: int, broken: bool = False, operation: str = "deploy_model"):
        content = model_bundle(version, broken)
        return job_document(self.signer, manifest_for(content, version, counter, self.target), operation), content

    def active(self, kind: str = "model") -> str | None:
        record = self.deployment.engine.state["active"][kind]
        return record["version"] if record else None

    def max_count_gap_s(self) -> float:
        times = sorted(datetime.fromisoformat(e["ts"].replace("Z", "+00:00")) for e in self.counts())
        return max((b - a).total_seconds() for a, b in zip(times, times[1:], strict=False))


def _rejection_cases(bench: Bench) -> list[tuple[str, str, dict, bytes]]:
    """Los cinco casos de PV-14: (nombre, código esperado, documento, archivo servido)."""
    signer, target = bench.signer, bench.target
    document, content = bench.model("1.2.0", 3)
    forged = {**document, "artifact": {**document["artifact"], "signature": Signer().sign({"v": 1})[1]}}
    old_document, old_content = bench.model("1.0.0", 1)
    agent = agent_bundle("0.2.0")
    other_kind = job_document(signer, manifest_for(agent, "0.2.0", 3, target, "agent"), "deploy_model")
    other_env = "env:prod" if target != "env:prod" else "env:dev"
    elsewhere = job_document(signer, manifest_for(content, "1.2.0", 3, other_env))
    altered = content[:-1] + bytes([content[-1] ^ 1])
    return [
        ("firma inválida", "signature_invalid", forged, content),
        ("contador antiguo", "counter_not_monotonic", old_document, old_content),
        ("manifiesto de agente como modelo", "kind_mismatch", other_kind, agent),
        ("destino de otro entorno", "target_mismatch", elsewhere, content),
        ("archivo alterado (CP-38)", "hash_mismatch", document, altered),
    ]


async def _scenario(bench: Bench) -> list[dict]:
    cases: list[dict] = []

    async def case(name, status, code, document, content, active, expired=0, kind="model"):
        job = await bench.run_job(f"job-{len(cases) + 1}", document, content, expired)
        got = (job["status"], job["details"].get("code"), bench.active(kind))
        cases.append({"case": name, "status": got[0], "code": got[1], "active": got[2],
                      "ok": got == (status, code, active)})  # fmt: skip

    await bench.step()
    first, first_content = bench.model("1.0.0", 1)
    await case("despliegue inicial", "SUCCEEDED", "ok", first, first_content, "1.0.0")
    await case("segunda versión", "SUCCEEDED", "ok", *bench.model("1.1.0", 2), "1.1.0")
    for name, code, document, content in _rejection_cases(bench):
        await case(name, "REJECTED", code, document, content, "1.1.0")
    current, current_content = bench.model("1.1.0", 2, operation="rollback_model")
    await case("reversión a otra versión", "REJECTED", "rollback_not_previous", current, current_content, "1.1.0")
    back = {**first, "operation": "rollback_model"}
    downloads = bench.jobs.downloads
    await case("reversión a la anterior sin descargar", "SUCCEEDED", "ok", back, first_content, "1.0.0")
    cases[-1]["ok"] &= bench.jobs.downloads == downloads
    broken = bench.model("1.2.0", 3, broken=True)
    await case("modelo que no arranca", "FAILED", "rolled_back", *broken, "1.0.0")
    await case("URL vencida y renovada", "SUCCEEDED", "ok", *bench.model("1.3.0", 4), "1.3.0", expired=2)
    content = agent_bundle("0.2.0")
    update = job_document(bench.signer, manifest_for(content, "0.2.0", 1, bench.target, "agent"), "update_agent")
    await case("actualización del agente", "SUCCEEDED", "ok", update, content, "0.2.0", kind="agent")
    await bench.step()
    await bench.node.agent.flush()
    return cases


async def run_pv14(workdir: Path, publisher: Publisher | None = None) -> dict:
    bench = Bench(workdir, publisher or FilePublisher(workdir / "messages.jsonl"))
    try:
        cases = await _scenario(bench)
        events = [e for e in bench.recorder.bodies("event") if e["code"] == "deploy_failed"]
        summary = {
            "cases": cases,
            "deploy_failed": [e["detail"]["code"] for e in events],
            "restarts": bench.restarts,
            "minutes": bench.steps,
            "minutes_without_count": bench.steps_without_count,
            "max_count_gap_s": bench.max_count_gap_s(),
        }
    finally:
        bench.node.close()
    summary["ok"] = (
        all(c["ok"] for c in cases)
        and summary["minutes_without_count"] == 0
        and summary["max_count_gap_s"] <= MAX_COUNT_GAP_S
    )
    return summary


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="spazia_node.deploy.pv14", description="PV-14 sobre un nodo emulado")
    parser.add_argument("--out", type=Path, default=Path("out"))
    out = parser.parse_args(argv).out
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as workdir:
        summary = asyncio.run(run_pv14(Path(workdir), FilePublisher(out / "pv14-messages.jsonl")))
    (out / "pv14.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    for case in summary["cases"]:
        print(f"{'cumple' if case['ok'] else 'NO CUMPLE'} · {case['case']}: {case['status']} {case['code']}")
    print(
        f"reinicios {summary['restarts']}; minutos {summary['minutes']}, "
        f"sin conteo {summary['minutes_without_count']}; "
        f"intervalo máximo entre conteos {summary['max_count_gap_s']:.0f} s (tope {MAX_COUNT_GAP_S})"
    )
    print("PV-14 emulado: " + ("cumple" if summary["ok"] else "no cumple"))
    return 0 if summary["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
