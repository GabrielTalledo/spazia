"""Regresión del vaivén del *Shadow* `zones` (EV-103, FE-66, R27, INV-01): con un broker que se comporta como IoT
Core, tras activar, apagar y reactivar el conteo el *Shadow* queda en reposo y la cola de datos se sigue vaciando.
Frontera S: reloj simulado, enlace real (`Link`) sobre un broker en memoria con latencia de PUBACK.
"""

from __future__ import annotations

import asyncio
import json
import random
from datetime import timedelta

from sim import START, StopClock, run_sim

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedClock,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue
from spazia_node.transport import FakeTransport, Link
from spazia_node.vision.zone_set import ZoneStore
from spazia_node.vision.zones_shadow import ZonesShadow, subscriptions, zones_topic

THING = "node-0002"
PUBACK_S = 0.3  # latencia del PUBACK: más que el relleno de una ficha (0,25 s), como en la nube


def zone_doc(version: int, right_edge: int = 320) -> dict:
    return {
        "schema": "zone-set/1",
        "zones_version": version,
        "image_width_px": 320,
        "zones": [
            {"zone_id": "0192f0a0-0000-7000-8000-000000000101", "name": "left",
             "polygon_px": [0, 0, 160, 0, 160, 240, 0, 240]},
            {"zone_id": "0192f0a0-0000-7000-8000-000000000102", "name": "right",
             "polygon_px": [160, 0, right_edge, 0, right_edge, 240, 160, 240]},
        ],
    }  # fmt: skip


class ZonesBroker(FakeTransport):
    """Broker con el *Shadow* `zones` de IoT Core: `get` responde el documento y cada `update` aceptado o cambio del
    deseado publica `update/delta` con los campos del deseado que difieren del reportado (asíncrono, como el SDK)."""

    def __init__(self, clock: SimulatedClock) -> None:
        super().__init__()
        self.clock = clock
        self.desired: dict | None = None
        self.reported: dict = {}
        self.marks: list[tuple] = []  # (hora simulada, tópico) de cada publicación con PUBACK

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        await SimulatedClock.sleep(self.clock, PUBACK_S)
        await super().publish(topic, payload, qos)
        self.marks.append((self.clock.now(), topic))
        if topic == zones_topic(THING, "get") and self.desired is not None:
            self._send("get/accepted", {"state": {"desired": self.desired, "reported": self.reported}})
        elif topic == zones_topic(THING, "update"):
            self.reported.update(json.loads(payload)["state"]["reported"])
            self._delta()

    def set_desired(self, doc: dict) -> None:
        self.desired = doc
        self._delta()

    def _delta(self) -> None:
        if self.desired is None:
            return
        delta = {k: v for k, v in self.desired.items() if self.reported.get(k) != v}
        if delta:
            self._send("update/delta", {"state": delta})

    def _send(self, suffix: str, doc: dict) -> None:
        if self.connected:
            asyncio.ensure_future(self.deliver(zones_topic(THING, suffix), json.dumps(doc).encode()))


async def _together(*coros) -> None:
    await asyncio.gather(*coros)


def _agent(tmp_path, clock, link) -> Agent:
    parts = (SimulatedEnvironmentSensor(clock), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource())
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    agent = Agent(THING, NodeConfig(), Controllers(clock, *parts), queue, link, state_dir=tmp_path / "state")
    zones = ZonesShadow(THING, ZoneStore(tmp_path / "state"), link, agent.shadow.bucket, clock)
    agent.shadow.followers.append(zones)
    for topic in subscriptions(THING):
        agent.register_route(topic, zones.on_message)
    link.handler = agent.handle_message
    return agent


def test_el_shadow_zones_queda_en_reposo_y_la_cola_se_vacia_tras_reactivar_el_conteo(tmp_path):
    plan = {2: zone_doc(2), 8: zone_doc(2), 12: zone_doc(3, right_edge=300)}  # activar, reactivar, editar

    def hook(clock: StopClock) -> None:
        minute = int((clock.now() - START).total_seconds() // 60)
        if (doc := plan.pop(minute, None)) is not None:
            broker.set_desired(doc)

    clock = StopClock(end=START + timedelta(minutes=20), hook=hook)
    broker = ZonesBroker(clock)
    link = Link(broker, clock, random.Random(7), "iot.example.test", THING)
    agent = _agent(tmp_path, clock, link)
    run_sim(_together(link.run(), agent.run()))
    marks = broker.marks

    zones = [(at, topic) for at, topic in marks if "/shadow/name/zones/" in topic]
    quiet = [topic for at, topic in zones if at >= START + timedelta(minutes=14)]
    assert broker.reported == {"zones_version": 3}
    assert quiet == [], f"{len(quiet)} publicaciones del Shadow `zones` en reposo: vaivén sin fin"
    assert len(zones) <= 12, f"{len(zones)} publicaciones del Shadow `zones` en 20 min"
    kinds = [topic.rsplit("/", 1)[1] for _, topic in marks]
    assert kinds.count("readings") >= 17 and kinds.count("heartbeat") >= 1, kinds.count("readings")
    assert agent.queue.depth() <= 1, "la cola de datos quedó retenida por el tráfico del Shadow"
    agent.commands.close()
    agent.queue.close()


class GreedyFollower:
    """*Shadow* seguidor que siempre tiene algo por publicar y toma toda ficha que encuentra (nube que no se calla)."""

    pending = True

    def __init__(self, bucket) -> None:
        self.bucket = bucket
        self.taken = 0

    def relink(self) -> None:
        pass

    async def pump(self) -> bool:
        while self.bucket.try_take():
            self.taken += 1
        return True


def test_la_cola_de_datos_se_vacia_aunque_el_trafico_de_control_no_pare(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=10))
    transport = FakeTransport()
    link = Link(transport, clock, random.Random(3), "iot.example.test", THING)
    agent = _agent(tmp_path, clock, link)
    greedy = GreedyFollower(agent.shadow.bucket)
    agent.shadow.followers.append(greedy)
    run_sim(_together(link.run(), agent.run()))
    kinds = [topic.rsplit("/", 1)[1] for topic, _, _ in transport.published]
    assert greedy.taken > 0
    assert kinds.count("readings") >= 8 and kinds.count("heartbeat") >= 1, kinds
    assert agent.queue.depth() <= 1, "el tráfico de control acaparó el cubo y retuvo la cola de datos"
    agent.commands.close()
    agent.queue.close()
