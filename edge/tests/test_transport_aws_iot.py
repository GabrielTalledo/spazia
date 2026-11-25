"""R30 e INV-01 en el adaptador del SDK y en el enlace (S: cliente del SDK doble, sin red ni certificados reales)."""

from __future__ import annotations

import asyncio
import random
from concurrent.futures import Future
from datetime import timedelta
from pathlib import Path
from types import SimpleNamespace

import pytest
from sim import START, StopClock

from spazia_node.publisher import OutboxSender
from spazia_node.queue import OutboxQueue
from spazia_node.transport import FakeTransport, Link, aws_iot
from spazia_node.transport.base import ConnectParams, PublishRejectedError

PARAMS = ConnectParams("iot.example.test", 8883, None, "thing-01")


class SdkClient:
    """Doble del cliente MQTT 5 del SDK: guarda los callbacks y responde el PUBACK con el código pedido."""

    def __init__(self, options: dict, reason_code: int) -> None:
        self.options = options
        self.reason_code = reason_code
        self.stopped = False

    def start(self) -> None:
        self.options["on_lifecycle_connection_success"](None)

    def stop(self) -> None:
        self.stopped = True

    def publish(self, _packet) -> Future:
        done: Future = Future()
        done.set_result(SimpleNamespace(puback=SimpleNamespace(reason_code=self.reason_code)))
        return done

    def received(self, topic: str) -> None:
        packet = SimpleNamespace(topic=topic, payload=b"{}")
        self.options["on_publish_received"](SimpleNamespace(publish_packet=packet))


def _sdk(monkeypatch, reason_code: int = 0) -> list[SdkClient]:
    clients: list[SdkClient] = []

    def build(**options):
        clients.append(SdkClient(options, reason_code))
        return clients[-1]

    monkeypatch.setattr(aws_iot.mqtt5_client_builder, "mtls_from_path", build)
    return clients


def test_r30_reconnect_stops_previous_client_and_ignores_its_late_callbacks(monkeypatch):
    clients = _sdk(monkeypatch)
    lost: list[int] = []
    got: list[str] = []

    async def scenario() -> None:
        transport = aws_iot.AwsIotTransport(Path("c.pem"), Path("k.pem"))
        transport.on_disconnect = lambda: lost.append(1)
        transport.on_message = lambda topic, _payload: got.append(topic)
        await transport.connect(PARAMS)
        await transport.connect(PARAMS)
        old, current = clients
        assert old.stopped and not current.stopped  # nunca dos clientes vivos con el mismo clientid
        old.options["on_lifecycle_disconnection"](None)  # callbacks tardíos del cliente anterior
        old.received("viejo")
        current.received("vigente")
        for _ in range(3):
            await asyncio.sleep(0)
        assert lost == [] and got == ["vigente"]
        current.options["on_lifecycle_disconnection"](None)
        await asyncio.sleep(0)
        assert lost == [1]

    asyncio.run(scenario())


@pytest.mark.parametrize(("code", "accepted"), [(0, True), (16, True), (135, False), (151, False)])
def test_inv01_puback_reason_code_other_than_0_or_16_raises(monkeypatch, code, accepted):
    _sdk(monkeypatch, reason_code=code)

    async def scenario() -> None:
        transport = aws_iot.AwsIotTransport(Path("c.pem"), Path("k.pem"))
        await transport.connect(PARAMS)
        if accepted:
            await transport.publish("t/readings", b"{}")
        else:
            with pytest.raises(PublishRejectedError):
                await transport.publish("t/readings", b"{}")

    asyncio.run(scenario())


class RejectingTransport(FakeTransport):
    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        raise PublishRejectedError(135)


def test_inv01_rejected_puback_keeps_message_pending_and_link_up(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=5))
    link = Link(RejectingTransport(), clock, random.Random(1), "iot.example.test", "thing-01")
    queue = OutboxQueue(str(tmp_path / "q.sqlite"))
    sender = OutboxSender(queue, link, clock, timedelta(seconds=120))
    queue.enqueue("t/readings", {"n": 1}, START)

    async def scenario() -> None:
        assert await link._connect_once()
        assert await sender.flush() == 0

    asyncio.run(scenario())
    assert queue.depth() == 1 and link.connected  # el broker respondió: no es caída, el mensaje sigue pendiente
    queue.close()


class HangingTransport(FakeTransport):
    async def publish(self, topic: str, payload: bytes, qos: int = 1) -> None:
        await asyncio.Event().wait()  # el PUBACK no llega nunca


def test_r30_publish_without_puback_expires_and_marks_the_link_lost():
    clock = StopClock(end=START + timedelta(minutes=5))
    link = Link(HangingTransport(), clock, random.Random(1), "iot.example.test", "thing-01", publish_timeout_s=0.05)

    async def scenario() -> bool:
        assert await link._connect_once()
        return await asyncio.wait_for(link.publish("t/readings", {"n": 1}), 5)

    assert asyncio.run(scenario()) is False
    assert not link.connected


class LoggingTransport(FakeTransport):
    def __init__(self) -> None:
        super().__init__()
        self.log: list[str] = []

    async def connect(self, params: ConnectParams) -> None:
        self.log.append("connect")
        await super().connect(params)

    async def disconnect(self) -> None:
        self.log.append("disconnect")
        await super().disconnect()


def test_r30_link_closes_the_lost_client_before_reconnecting():
    transport = LoggingTransport()

    def hook(c: StopClock) -> None:
        transport.up = True

    clock = StopClock(end=START + timedelta(minutes=2), hook=hook)
    link = Link(transport, clock, random.Random(1), "iot.example.test", "thing-01")

    async def scenario() -> None:
        task = asyncio.create_task(link.run())
        for _ in range(5):
            await asyncio.sleep(0)
        transport.drop()
        for _ in range(50):
            await asyncio.sleep(0)
            if transport.log.count("connect") >= 2:
                break
        await link.stop()
        await asyncio.gather(task, return_exceptions=True)

    asyncio.run(scenario())
    assert transport.log[:3] == ["connect", "disconnect", "connect"]
