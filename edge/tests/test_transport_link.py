"""R30 y X-09 (S: transporte doble y reloj simulado): parámetros del enlace, reconexión con jitter y paso al 443."""

from __future__ import annotations

import asyncio
import json
import random
from datetime import timedelta

from sim import START, SimulationEnd, StopClock, run_sim

from spazia_node.transport import ALPN_MQTT, FakeTransport, Link


def make_link(clock, transport=None, seed=3):
    transport = transport or FakeTransport()
    return Link(transport, clock, random.Random(seed), "iot.example.test", "thing-01"), transport


def test_r30_connect_params_and_commands_subscription():
    clock = StopClock(end=START + timedelta(seconds=5))
    link, transport = make_link(clock)
    transport.up = True

    async def scenario():
        task = asyncio.create_task(link.run())
        for _ in range(20):
            await asyncio.sleep(0)
        await link.stop()
        await task

    asyncio.run(scenario())
    params = transport.connect_log[0]
    assert (params.host, params.port, params.alpn, params.client_id) == ("iot.example.test", 8883, None, "thing-01")
    assert (params.keep_alive_s, params.session_expiry_s, params.clean_start) == (60, 3600, False)
    assert transport.subscriptions == [("tesis-spazia/dev/v1/thing-01/commands", 1)]


def test_r30_x09_backoff_between_1_and_120_s_with_jitter_and_port_fallback():
    clock = StopClock(end=START + timedelta(hours=2))
    link, transport = make_link(clock)
    transport.up = False
    run_sim(link.run())
    delays = link.delays
    assert len(delays) > 10
    assert all(1.0 <= d <= 120.0 for d in delays)
    assert len(set(delays)) == len(delays), "sin jitter: hay esperas idénticas"
    assert max(delays) > 60, "la espera no crece hacia el tope de 120 s"
    assert all(d <= min(120.0, 2 ** (i + 1)) for i, d in enumerate(delays[:6]))
    ports = [(p.port, p.alpn) for p in transport.connect_log]
    assert ports[:3] == [(8883, None)] * 3
    assert ports[3] == (443, ALPN_MQTT)


def test_x09_loop_resumes_after_disconnect_and_after_broker_drop():
    clock = StopClock()
    link, transport = make_link(clock)

    async def scenario():
        task = asyncio.create_task(link.run())
        for _ in range(10):
            await asyncio.sleep(0)
        assert link.connected
        await link.disconnect()
        assert not link.connected
        for _ in range(20):
            await asyncio.sleep(0)
        assert link.connected, "tras disconnect el bucle no reanudó"
        transport.drop()
        transport.up = True
        for _ in range(20):
            await asyncio.sleep(0)
        assert link.connected, "tras la caída del broker el bucle no reanudó"
        await link.stop()
        await task

    asyncio.run(scenario())
    assert len(transport.connect_log) >= 3


def test_r30_publish_returns_false_without_link_and_never_raises():
    link, transport = make_link(StopClock())
    assert asyncio.run(link.publish("t", {"a": 1})) is False
    link.connected = True  # el transporte falla al publicar: el enlace lo trata como caída
    assert asyncio.run(link.publish("t", {"a": 1})) is False
    assert link.connected is False and transport.published == []


def test_r30_publish_sends_json_qos1_with_at_most_10_in_flight():
    clock = StopClock()
    link, transport = make_link(clock)

    async def scenario():
        task = asyncio.create_task(link.run())
        for _ in range(10):
            await asyncio.sleep(0)
        results = await asyncio.gather(*(link.publish(f"t/{i}", {"n": i}) for i in range(40)))
        await link.stop()
        await task
        return results

    results = asyncio.run(scenario())
    assert all(results) and len(transport.published) == 40
    topic, body, qos = transport.published[0]
    assert qos == 1 and json.loads(body) == {"n": 0}
    assert 1 < transport.max_in_flight <= 10


def test_simulation_end_is_raised_by_clock_not_swallowed_by_link():
    clock = StopClock(end=START + timedelta(seconds=30))
    link, transport = make_link(clock)
    transport.up = False
    try:
        asyncio.run(link.run())
    except SimulationEnd:
        return
    raise AssertionError("el reloj debía cortar la simulación")
