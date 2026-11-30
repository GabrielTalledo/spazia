"""Orquestación del emulador para las mediciones: N nodos a 1×, marcas por mensaje, corte de enlace y repetidos.

Destinos: `local-queue` (corrida en seco: cola local con el cuerpo de la regla) e `iot` (nodos emulados con identidad
propia contra IoT Core, con Shadow y órdenes: el mismo agente por el transporte real). El emulador no se edita.
Uso: python tools/measure/measurelib/fleet_runner.py --sink local-queue --queue-url URL --nodes 1 --minutes 3 --out DIR
"""
from __future__ import annotations

import argparse
import asyncio
import json
import os
import random
import sys
import time
from dataclasses import replace
from datetime import UTC, datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import measurelib  # noqa: E402,F401  (añade edge/ al camino)
from measurelib.recorder import Recorder, TracingPublisher  # noqa: E402
from spazia_node.emulator.faults import FaultPlan, parse_fault  # noqa: E402
from spazia_node.emulator.node import EmulatedNode  # noqa: E402
from spazia_node.emulator.scenarios import SCENARIOS, ScenarioState  # noqa: E402
from spazia_node.publisher import Publisher  # noqa: E402
from spazia_node.shadow import shadow_topic  # noqa: E402
from spazia_node.transport.base import Transport  # noqa: E402
from spazia_node.transport.emulation import FaultyPublisher  # noqa: E402


class GateTransport(Transport):
    """Envoltura con interruptor: con `down` el enlace cae y no reconecta (corte de red del nodo, CP-16)."""

    def __init__(self, inner: Transport) -> None:
        self.inner, self.down = inner, False
        inner.on_disconnect = lambda *a: self.on_disconnect and self.on_disconnect()

        async def fwd(topic: str, payload: bytes) -> None:
            if self.on_message and not self.down:
                await self.on_message(topic, payload)

        inner.on_message = fwd

    async def connect(self, params) -> None:
        if self.down:
            raise ConnectionError("enlace cortado por el arnés")
        await self.inner.connect(params)

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        if self.down:
            raise ConnectionError("enlace cortado por el arnés")
        await self.inner.publish(topic, payload, qos)

    async def subscribe(self, topic: str, qos: int = 1) -> None:
        await self.inner.subscribe(topic, qos)

    async def disconnect(self) -> None:
        await self.inner.disconnect()


class RealClock:
    async def sleep(self, seconds: float) -> None:
        await asyncio.sleep(seconds)


class WallNow:
    """Hora real para el cubo de fichas del agente.

    El reloj simulado del emulador solo avanza al terminar cada `sleep`; entre saltos el cubo no recibe tiempo, de modo
    que los acuses esperaban al próximo salto y salían en ráfagas de ~9/s (por encima del 5/s del núcleo). Un nodo real
    usa reloj real: el cubo se mide con la hora de pared (capacidad 1, 4 fichas/s), sin tocar el código del agente."""

    def now(self):
        return datetime.now(UTC)


class Deferred(Publisher):
    target: Publisher | None = None

    async def publish(self, topic: str, payload: dict) -> bool:
        return await self.target.publish(topic, payload) if self.target else False


def _parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="fleet_runner")
    p.add_argument("--sink", choices=("local-queue", "iot"), default="local-queue")
    p.add_argument("--queue-url")
    p.add_argument("--nodes", type=int, default=1)
    p.add_argument("--node-ids", help="ids separados por comas; por defecto emu-node-NN")
    p.add_argument("--minutes", type=int, default=3)
    p.add_argument("--seed", type=int, default=1)
    p.add_argument("--scenario", default="heat_wave", choices=list(SCENARIOS))
    p.add_argument("--fault", action="append", default=[])
    p.add_argument("--on-change", type=int, choices=(0, 1), default=1)
    p.add_argument("--env", default=os.environ.get("SPAZIA_IOT_ENVIRONMENT", "dev"))
    p.add_argument("--cut-at", type=float, help="s desde el inicio: se corta el enlace")
    p.add_argument("--cut-for", type=float, default=0.0)
    p.add_argument("--inject-repeat", type=int, default=0, help="N repeticiones de un mismo mensaje (RNF-06)")
    p.add_argument("--inject-at", type=float, default=20.0)
    p.add_argument("--inject-rate", type=float, default=3.0, help="mensajes/s de las repeticiones; por debajo del límite de 5/s de R27, que se aplica antes de la deduplicación")
    p.add_argument("--no-align", action="store_true", help="no esperar al minuto exacto (solo pruebas)")
    p.add_argument("--out", type=Path, required=True)
    return p


def _local_factory(a):
    from spazia_node.transport.local_queue import LocalQueuePublisher, boto_sender
    if not a.queue_url:
        raise SystemExit("error: --sink local-queue necesita --queue-url")
    sender = boto_sender(a.queue_url)
    return lambda: LocalQueuePublisher(sender)


def _iot_parts(node_id: str, deferred: Deferred, node: EmulatedNode, tasks: list, gates: dict) -> None:
    from spazia_node.transport import Link
    from spazia_node.transport.aws_iot import AwsIotTransport
    cdir = Path(os.environ["SPAZIA_NODE_CERT_DIR"])  # <id>.cert.pem y <id>.private.key; nunca se imprimen
    ca = cdir / "AmazonRootCA1.pem"
    inner = AwsIotTransport(cdir / f"{node_id}.cert.pem", cdir / f"{node_id}.private.key", ca if ca.exists() else None)
    _wire(node_id, deferred, node, tasks, gates, inner, os.environ["SPAZIA_IOT_ENDPOINT"])


def _wire(node_id, deferred, node, tasks, gates, inner: Transport, endpoint: str) -> None:
    from spazia_node.transport import Link
    gate = GateTransport(inner)
    link = Link(gate, RealClock(), random.Random(), endpoint, node_id, env=node.agent.config.env)  # type: ignore[arg-type]
    link.extra_topics = (shadow_topic(node_id, "get/accepted"), shadow_topic(node_id, "update/delta"))
    link.handler = node.agent.handle_message
    deferred.target = link
    gates[node_id] = (gate, link)

    async def pump() -> None:
        while True:
            await node.agent.pump()
            await asyncio.sleep(1)

    tasks += [asyncio.ensure_future(link.run()), asyncio.ensure_future(pump())]


async def amain(a, transport_factory=None) -> int:
    """`transport_factory(node_id)` permite probar el cableado `iot` con un transporte en memoria."""
    a.out.mkdir(parents=True, exist_ok=True)
    ids = a.node_ids.split(",") if a.node_ids else [f"emu-node-{i + 1:02d}" for i in range(a.nodes)]
    if len(ids) != a.nodes:
        raise SystemExit("error: --node-ids debe traer un id por nodo")
    plan = FaultPlan([parse_fault(f) for f in a.fault])
    make_local = _local_factory(a) if a.sink == "local-queue" else None
    if not a.no_align:
        now = datetime.now(UTC)
        await asyncio.sleep(60 - (now.second + now.microsecond / 1e6) + 0.2)  # minuto exacto: reloj simulado = real a 1×
    start = datetime.now(UTC).replace(second=0, microsecond=0)
    t_start = time.time()
    print(f"START {int(start.timestamp() * 1000)}", flush=True)  # el orquestador sincroniza la carga de control
    rec, tasks, gates, nodes = Recorder(), [], {}, []
    if a.sink == "iot":
        # el `node_started` se encola al construir el nodo con env="dev", antes de `reconfigure`: sin esto su tópico
        # queda en `tesis_spazia_dev_ingest` (PUBACK 135) y bloquea la cola del nodo
        import spazia_node.agent as _agent
        _topic_for = _agent.topic_for
        _agent.topic_for = lambda _env, node_id, kind: _topic_for(a.env, node_id, kind)
    for i, nid in enumerate(ids):
        d = Deferred()
        d.target = make_local() if make_local else None
        node = EmulatedNode(i, nid, start, a.seed, plan, ScenarioState(a.scenario),
                            FaultyPublisher(TracingPublisher(d, nid, rec)), 1.0, baseline_dropouts=not plan.specs)
        node.agent.reconfigure(replace(node.agent.config, env=a.env, on_change=bool(a.on_change)))
        if a.sink == "iot":
            bucket = node.agent._outbox.bucket
            bucket._clock, bucket._stamp = WallNow(), datetime.now(UTC)
            if transport_factory:
                _wire(nid, d, node, tasks, gates, transport_factory(nid), "fake")
            else:
                _iot_parts(nid, d, node, tasks, gates)
        nodes.append(node)

    async def loop(node: EmulatedNode) -> None:
        for _ in range(a.minutes):
            await node.step()

    async def cut() -> None:
        await asyncio.sleep(a.cut_at)
        for n in nodes:
            n.publisher.set_disconnected(True)
            if n.node_id in gates:
                gates[n.node_id][0].down = True
                await gates[n.node_id][1].disconnect()
        await asyncio.sleep(a.cut_for)
        for n in nodes:
            if n.node_id in gates:
                gates[n.node_id][0].down = False
            n.publisher.set_disconnected(False)

    async def inject() -> None:
        await asyncio.sleep(a.inject_at)
        n = nodes[0]
        msg = n.agent._build("event", {"code": "node_started", "ts": start.strftime("%Y-%m-%dT%H:%M:%SZ"),
                                       "detail": {"agent": "spazia_node", "probe": "repeat"}}, "on_change")
        topic = f"$aws/rules/tesis_spazia_{a.env}_ingest/v1/{n.node_id}/event"
        # Sin esperar cada acuse: la espera limitaba la tasa real a la latencia de ida y vuelta.
        loop = asyncio.get_running_loop()
        began, pending = loop.time(), []
        for i in range(a.inject_repeat + 1):
            await asyncio.sleep(max(0.0, began + i / a.inject_rate - loop.time()))
            pending.append(asyncio.create_task(n.publisher.inner.publish(topic, msg)))
        elapsed = round(loop.time() - began, 2)
        sent = sum(int(ok) for ok in await asyncio.gather(*pending))
        (a.out / "inject.json").write_text(json.dumps({"node_id": n.node_id, "msg_id": msg["msg_id"], "published": sent,
                                                       "repeats": a.inject_repeat,
                                                       "send_seconds": elapsed}), encoding="utf-8")

    aux = []
    if a.cut_at is not None:
        aux.append(cut())
    if a.inject_repeat:
        aux.append(inject())
    await asyncio.gather(*(loop(n) for n in nodes), *aux)
    await asyncio.sleep(2)
    for t in tasks:
        t.cancel()
    for n in nodes:
        n.close()
    rec.write(a.out / "marks.csv")
    (a.out / "run.json").write_text(json.dumps({
        "sink": a.sink, "nodes": ids, "minutes": a.minutes, "seed": a.seed, "scenario": a.scenario, "env": a.env,
        "on_change": a.on_change, "faults": a.fault, "start_ms": int(start.timestamp() * 1000),
        "end_ms": int(time.time() * 1000), "duration_s": round(time.time() - t_start, 1)}, indent=1), encoding="utf-8")
    ok = sum(r["ok"] for r in rec.rows)
    print(f"flota {a.sink}: {len(ids)} nodos, {a.minutes} min, {len(rec.rows)} publicaciones ({ok} con acuse); salida en {a.out}")
    return 0


def main(argv=None) -> int:
    return asyncio.run(amain(_parser().parse_args(argv)))


if __name__ == "__main__":
    raise SystemExit(main())
