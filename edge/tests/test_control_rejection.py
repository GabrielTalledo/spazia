"""PUBACK de rechazo en tópicos de control y reconexión tras corte largo (R30, X-09, INV-01, PV-04). Frontera S:
transporte doble con rechazo 135 («no autorizado») o red caída, y reloj simulado.
"""

from __future__ import annotations

import asyncio
import logging
import random
from concurrent.futures import Future
from datetime import timedelta
from pathlib import Path

from sim import START, StopClock, run_sim

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue
from spazia_node.transport import FakeTransport, Link, aws_iot
from spazia_node.transport.base import ConnectParams, PublishRejectedError
from spazia_node.vision.zone_set import ZoneStore
from spazia_node.vision.zones_shadow import ZonesShadow

THING = "node-0001"
NOT_AUTHORIZED = 135


class ZonesDenied(FakeTransport):
    """Broker cuya política no concede el Shadow `zones`: responde PUBACK 135 a esos tópicos."""

    def __init__(self) -> None:
        super().__init__()
        self.denied: list[str] = []

    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        if "/shadow/name/zones/" in topic and self.connected:
            self.denied.append(topic)
            raise PublishRejectedError(NOT_AUTHORIZED)
        await super().publish(topic, payload, qos)


async def _together(*coros) -> None:
    await asyncio.gather(*coros)


def _agent(tmp_path, clock, link) -> Agent:
    parts = (SimulatedEnvironmentSensor(clock), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource())
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    agent = Agent(THING, NodeConfig(), Controllers(clock, *parts), queue, link, state_dir=tmp_path / "state")
    zones = ZonesShadow(THING, ZoneStore(tmp_path / "state"), link, agent.shadow.bucket, clock)
    agent.shadow.followers.append(zones)
    return agent


def test_rechazo_135_del_shadow_zones_no_frena_latido_ni_telemetria(tmp_path, caplog):
    clock = StopClock(end=START + timedelta(minutes=10))
    transport = ZonesDenied()
    link = Link(transport, clock, random.Random(5), "iot.example.test", THING)
    agent = _agent(tmp_path, clock, link)
    caplog.set_level(logging.WARNING, logger="spazia_node")
    run_sim(_together(link.run(), agent.run()))
    kinds = [topic.rsplit("/", 1)[1] for topic, _, _ in transport.published]
    assert link.connected
    assert kinds.count("heartbeat") >= 1 and kinds.count("readings") >= 8, kinds
    assert agent.queue.depth() <= 1, "la cola de datos no se vació con el Shadow `zones` rechazado"
    assert 2 <= len(transport.denied) <= 12, f"{len(transport.denied)} intentos en 10 min: sin espera exponencial"
    assert len(transport.connect_log) == 1, "un rechazo del broker se trató como caída del enlace"
    logged = [r.getMessage() for r in caplog.records if "control_publish_rejected" in r.getMessage()]
    assert logged and '"reason_code": 135' in logged[0] and "zones/get" in logged[0]
    agent.commands.close()
    agent.queue.close()


def test_la_espera_del_reintento_crece_con_tope_y_fluctuacion(tmp_path):
    from spazia_node.retry import CAP_S, Backoff

    clock = StopClock()
    backoff = Backoff(clock, random.Random(7))
    delays = [backoff.reject("t", NOT_AUTHORIZED) for _ in range(20)]
    assert all(backoff.base_s <= d <= CAP_S for d in delays)
    assert max(delays) > CAP_S / 2 and len(set(delays)) == len(delays)
    assert not backoff.ready()
    backoff.reset()
    assert backoff.ready()


class NetworkCut(FakeTransport):
    """La red (no el broker) cae: el sondeo TCP falla mientras `up` es False."""

    def __init__(self, clock) -> None:
        super().__init__()
        self.clock = clock
        self.linked_at = None

    async def connect(self, params) -> None:
        await super().connect(params)
        self.linked_at = self.linked_at or self.clock.now()

    async def reachable(self, params) -> bool:
        return self.up


def test_pv04_reconecta_en_menos_de_60_s_tras_volver_la_red_aunque_la_espera_llegue_al_tope():
    restored = START + timedelta(minutes=30)
    clock = StopClock(end=restored + timedelta(minutes=5), hook=lambda c: setattr(transport, "up", c.now() >= restored))
    transport = NetworkCut(clock)
    transport.up = False
    link = Link(transport, clock, random.Random(11), "iot.example.test", THING)

    async def ticks() -> None:  # con el enlace arriba `run` solo espera la caída: algo debe avanzar el reloj
        while True:
            await clock.sleep(1)

    run_sim(_together(link.run(), ticks()))
    assert max(link.delays) > 60, "el corte no fue lo bastante largo para llegar al tope de la espera"
    assert link.connected and transport.linked_at is not None
    assert transport.linked_at - restored <= timedelta(seconds=60), transport.linked_at - restored


class BrokerRefuses(FakeTransport):
    """La red responde pero el broker rechaza el CONNECT: el sondeo no debe acortar la espera."""

    async def connect(self, params) -> None:
        self.connect_log.append(params)
        raise ConnectionError("CONNACK rechazado")

    async def reachable(self, params) -> bool:
        return True


def test_con_la_red_disponible_el_sondeo_no_acorta_la_espera_exponencial():
    clock = StopClock(end=START + timedelta(hours=1))
    transport = BrokerRefuses()
    link = Link(transport, clock, random.Random(3), "iot.example.test", THING)
    run_sim(link.run())
    assert len(transport.connect_log) <= len(link.delays) + 1 < 80, "reintentos de CONNECT sin espera"


class SilentSdkClient:
    """Cliente del SDK que nunca entrega el PUBACK (el enlace cayó con la publicación en vuelo)."""

    def __init__(self, options: dict) -> None:
        self.options = options

    def start(self) -> None:
        self.options["on_lifecycle_connection_success"](None)

    def stop(self) -> None:
        pass

    def publish(self, _packet) -> Future:
        return Future()


def test_una_publicacion_en_vuelo_termina_al_caer_el_enlace_sin_esperar_el_plazo(monkeypatch):
    clients: list[SilentSdkClient] = []
    monkeypatch.setattr(
        aws_iot.mqtt5_client_builder, "mtls_from_path", lambda **o: clients.append(SilentSdkClient(o)) or clients[-1]
    )

    async def scenario() -> type[BaseException] | None:
        transport = aws_iot.AwsIotTransport(Path("c.pem"), Path("k.pem"))
        await transport.connect(ConnectParams("iot.example.test", 8883, None, THING))
        pending = asyncio.ensure_future(transport.publish("t/readings", b"{}"))
        await asyncio.sleep(0)
        clients[-1].options["on_lifecycle_disconnection"](None)
        try:
            await asyncio.wait_for(pending, 1)
        except Exception as exc:  # noqa: BLE001 - se comprueba el tipo
            return type(exc)
        return None

    assert asyncio.run(scenario()) is ConnectionError
