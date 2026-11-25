"""R31, R29 (lado del agente), SD-05, X-05, X-06/X-07 y CP-04 del nodo (S: reloj simulado, publicador grabador)."""

from __future__ import annotations

import asyncio
from datetime import timedelta

from sim import NODE_KINDS, START, RecordingPublisher, StopClock, contract_examples, minutes, run_sim, validators

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.base import EnvironmentSensor
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue


class ScriptedSensor(EnvironmentSensor):
    """Entrega temperaturas de un guion por instante; el resto de variables, valores fijos."""

    def __init__(self, clock, script):
        self.clock, self.script = clock, script

    def read(self):
        elapsed = (self.clock.now() - START).total_seconds()
        return {"temperature": self.script(elapsed), "relative_humidity": 60.0, "uv_index": 3.0}


def build(tmp_path, clock, *, sensor=None, config=None, publisher=None, queue_path=None):
    publisher = publisher or RecordingPublisher(clock)
    ctl = Controllers(
        clock,
        sensor or SimulatedEnvironmentSensor(clock, 1),
        SimulatedDisplay(),
        SimulatedBuzzer(),
        SimulatedCountSource(1),
    )
    queue = OutboxQueue(str(queue_path or tmp_path / "q.sqlite"))
    return Agent("n-01", config or NodeConfig(), ctl, queue, publisher, state_dir=tmp_path / "state"), publisher, queue


def test_r31_day_has_at_most_20_percent_of_per_reading_messages_and_all_valid(tmp_path):
    clock = StopClock(end=START + timedelta(hours=24))
    agent, pub, _ = build(tmp_path, clock)
    run_sim(agent.run())
    readings = pub.of_kind("readings")
    per_reading_baseline = 24 * 3600 // 10  # CALCULADO: un mensaje por lectura de 10 s
    assert len(readings) <= 0.2 * per_reading_baseline
    assert 1000 <= len(readings) <= 1020  # D-05: 900 activos + 108 en reposo
    assert all(m["reason"] in ("periodic", "backfill") for m in readings)
    checks = validators((*NODE_KINDS, "shadow-reported"))
    for _, topic, payload in pub.sent:
        kind = topic.rsplit("/", 1)[1]
        if topic.startswith("$aws/things/"):  # Shadow `config`: `get` vacío y `reported` validado contra su esquema
            assert kind == "update" or payload == {}, topic
            kind, payload = ("shadow-reported", payload["state"]["reported"]) if kind == "update" else (None, None)
            if kind is None:
                continue
        errors = list(checks[kind].iter_errors(payload))
        assert not errors, (kind, errors[:1])


def test_r31_idle_hours_send_one_periodic_every_300s_with_closed_minutes(tmp_path):
    start = START.replace(hour=3) + timedelta(days=1)  # 03:00 UTC = 22:00 en Lima: empieza el reposo
    clock = StopClock(start, end=start + timedelta(hours=1))
    agent, pub, _ = build(tmp_path, clock)
    run_sim(agent.run())
    idle = [(t, p) for t, topic, p in pub.sent if topic.endswith("/readings")]
    steady = idle[2:]
    assert steady and all(len(p["readings"]) == 5 for _, p in steady)
    gaps = {round((b[0] - a[0]).total_seconds()) for a, b in zip(steady, steady[1:], strict=False)}
    assert gaps == {300}


def test_r31_occupancy_every_minute_active_and_on_change_when_level_changes(tmp_path):
    clock = StopClock(end=START + timedelta(hours=1))
    agent, pub, _ = build(tmp_path, clock, config=NodeConfig(occupancy_levels=(15, 25)))
    run_sim(agent.run())
    counts = pub.of_kind("occupancy")
    assert 58 <= len(counts) <= 61
    reasons = {m["reason"] for m in counts}
    assert reasons <= {"periodic", "on_change"} and "on_change" in reasons
    assert len(pub.of_kind("heartbeat")) in (12, 13)


def test_x05_minutes_sealed_on_the_edge_without_gaps_or_duplicates_under_drift(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=40))
    clock.drift = 0.7  # cada espera se pasa de largo; la agenda se recalcula con now()
    agent, pub, _ = build(tmp_path, clock)
    run_sim(agent.run())
    stamps = [m["ts"] for p in pub.of_kind("readings") for m in p["readings"]]
    assert len(stamps) >= 38
    assert stamps == minutes(START, len(stamps)) or stamps == minutes(START + timedelta(minutes=1), len(stamps))
    for payload in pub.of_kind("readings"):
        for minute in payload["readings"]:
            assert minute["ts"].endswith(":00Z")
            assert all(stat["n"] >= 3 for stat in minute["values"].values())


def test_cp04_minute_without_samples_has_nulls_and_n_zero_never_zero(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=10))
    sensor = SimulatedEnvironmentSensor(clock, 1, dropouts={"uv_index": {2, 3}})
    agent, pub, _ = build(tmp_path, clock, sensor=sensor)
    run_sim(agent.run())
    stats = [m["values"]["uv_index"] for p in pub.of_kind("readings") for m in p["readings"]]
    empty = [s for s in stats if s["n"] == 0]
    assert len(empty) == 2
    assert all(s["mean"] is None and s["min"] is None and s["max"] is None for s in empty)
    assert all(s["mean"] is not None for s in stats if s["n"] > 0)


def test_x06_x07_crossing_after_the_minute_seal_still_emits_threshold_crossed(tmp_path):
    # Dos de las tres últimas muestras del minuto superan 30 °C, pero la media del minuto queda bajo el umbral.
    def script(elapsed):
        return 31.0 if 120 <= elapsed < 180 and elapsed % 60 >= 40 else 22.0

    clock = StopClock(end=START + timedelta(minutes=8))
    config = NodeConfig(offline_rules=[{"var": "temperature", "gte": 30.0}])
    agent, pub, _ = build(tmp_path, clock, sensor=ScriptedSensor(clock, script), config=config)
    run_sim(agent.run())
    crossings = [e for e in pub.of_kind("event") if e["code"] == "threshold_crossed"]
    assert len(crossings) == 1, "un cruce sostenido debe emitir un solo evento (banda muerta)"
    detail = crossings[0]["detail"]
    assert detail["variable"] == "temperature" and detail["direction"] == "above" and detail["threshold"] == 30.0
    assert detail["value"] == 31.0
    minute_means = [m["values"]["temperature"]["mean"] for p in pub.of_kind("readings") for m in p["readings"]]
    assert max(minute_means) < 30.0
    assert not list(validators()["event"].iter_errors(crossings[0]))


def test_x06_rearms_after_dead_band_and_emits_again(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=25))
    config = NodeConfig(offline_rules=[{"var": "temperature", "gte": 30.0}])
    sensor = ScriptedSensor(clock, lambda t: 31.0 if t % 600 < 60 else 22.0)
    agent, pub, _ = build(tmp_path, clock, sensor=sensor, config=config)
    run_sim(agent.run())
    assert len([e for e in pub.of_kind("event") if e["code"] == "threshold_crossed"]) == 3


def test_x06_single_spike_does_not_cross(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=5))
    config = NodeConfig(offline_rules=[{"var": "temperature", "gte": 30.0}])
    sensor = ScriptedSensor(clock, lambda t: 40.0 if 100 <= t < 105 else 22.0)
    agent, pub, _ = build(tmp_path, clock, sensor=sensor, config=config)
    run_sim(agent.run())
    assert not [e for e in pub.of_kind("event") if e["code"] == "threshold_crossed"]


def test_sd05_without_valid_time_nothing_is_aggregated_or_queued_and_time_unsynced_is_sent(tmp_path):
    recover = START + timedelta(minutes=30)
    clock = StopClock(end=START + timedelta(minutes=45))
    clock.synchronized = False
    agent, pub, queue = build(tmp_path, clock)
    seen = {}

    def hook(c):
        c.synchronized = c.now() >= recover
        if START + timedelta(minutes=1) < c.now() < recover - timedelta(minutes=1):
            seen["state"], seen["depth"] = agent.state, queue.depth()

    clock.hook = hook
    run_sim(agent.run())
    assert seen == {"state": "degraded_clock", "depth": 0}
    assert len([e for e in pub.of_kind("event") if e["code"] == "time_unsynced"]) == 1
    stamps = [m["ts"] for p in pub.of_kind("readings") for m in p["readings"]]
    assert stamps and min(stamps) >= recover.strftime("%Y-%m-%dT%H:%M:00Z")
    assert agent.state == "operational"


def test_sd05_unsynced_event_is_retried_until_the_link_accepts_it(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=5))
    clock.synchronized = False
    agent, pub, _ = build(tmp_path, clock)
    pub.up = False

    def hook(c):
        pub.up = c.now() >= START + timedelta(minutes=2)

    clock.hook = hook
    run_sim(agent.run())
    assert len([e for e in pub.of_kind("event") if e["code"] == "time_unsynced"]) == 1


def test_r29_24h_outage_is_delivered_in_full_without_exceeding_the_bucket(tmp_path):
    outage_end = START + timedelta(hours=24)
    clock = StopClock(end=START + timedelta(hours=24, minutes=30))
    agent, pub, queue = build(tmp_path, clock)
    pub.up = False
    desired = next(d for n, d, _ in contract_examples("shadow-config") if n == "get-accepted-in-sync.json")
    arrival = outage_end + timedelta(seconds=30)  # el documento del Shadow llega en pleno vaciado
    tasks = []

    def hook(c):
        pub.up = c.now() >= outage_end
        if c.now() >= arrival and not tasks:
            tasks.append(asyncio.ensure_future(agent.handle_shadow_get({"state": desired["state"]})))

    clock.hook = hook
    run_sim(agent.run())
    assert tasks and agent.config.config_version == desired["state"]["desired"]["version"]
    drained_after = [t for t, topic, _ in pub.sent if not topic.startswith("$aws/things/") and t > arrival]
    assert len(drained_after) > 100  # el vaciado seguía en curso cuando llegó el documento
    reported_at = [t for t, topic, _ in pub.sent if topic.endswith("/shadow/name/config/update") and t >= arrival]
    assert reported_at  # la respuesta al documento también salió, y la ventana de abajo la cuenta
    ids = [p["msg_id"] for _, topic, p in pub.sent if not topic.startswith("$aws/things/")]  # el Shadow no lleva sobre
    assert len(ids) == len(set(ids))
    assert queue.depth() <= 12  # lo recién encolado y aún sin publicar
    stamps = [m["ts"] for p in pub.of_kind("readings") for m in p["readings"]]
    assert len(stamps) >= 24 * 60 - 1
    assert stamps == sorted(stamps) and len(set(stamps)) == len(stamps)  # cada minuto de la jornada llegó
    times = [t for t, _, _ in pub.sent]
    for index, moment in enumerate(times):
        window = sum(1 for other in times[index : index + 40] if other - moment <= timedelta(seconds=1))
        assert window <= 5  # capacidad 1 más 4 fichas por segundo, incluido el Shadow (umbral de R27)
    assert [p for p in pub.of_kind("readings") if p["reason"] == "backfill"]
    assert not [p for p in pub.of_kind("readings") if p["reason"] == "on_change"]
    assert any(e["code"] == "queue_high" for e in pub.of_kind("event"))


def test_r29_restart_with_full_queue_keeps_every_message_and_delivers_after(tmp_path):
    db = tmp_path / "q.sqlite"
    clock = StopClock(end=START + timedelta(hours=3))
    agent, pub, queue = build(tmp_path, clock, queue_path=db)
    pub.up = False
    run_sim(agent.run())
    stored = queue.depth()
    assert stored > 100
    queue.close()
    clock2 = StopClock(START + timedelta(hours=3), end=START + timedelta(hours=3, minutes=20))
    agent2, pub2, queue2 = build(tmp_path, clock2, queue_path=db)
    assert queue2.depth() == stored
    run_sim(agent2.run())
    assert len(pub2.sent) >= stored


def test_agent_waits_only_through_the_injected_clock(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=3))
    agent, _, _ = build(tmp_path, clock)
    real_sleep = asyncio.sleep

    async def only_yield(delay=0, *args, **kwargs):
        assert delay == 0, "espera fuera de clock.sleep"
        await real_sleep(0)

    asyncio.sleep = only_yield
    try:
        run_sim(agent.run())
    finally:
        asyncio.sleep = real_sleep


def test_hal_uses_relative_humidity_not_humidity():
    sample = SimulatedEnvironmentSensor(StopClock(), 1).read()
    assert "humidity" not in sample and "relative_humidity" in sample
