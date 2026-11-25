"""R29 (cola), R31 (envoltura y cubo): purga contada, reinicio, validación previa al encolado y cubo de fichas (S)."""

from __future__ import annotations

import asyncio
from datetime import timedelta

import pytest
from sim import START, RecordingPublisher, StopClock

from spazia_node.envelope import UuidV7Generator, build_message, check_message
from spazia_node.publisher import OutboxSender, ReadingsBatcher, TokenBucket, occupancy_level
from spazia_node.queue import OutboxQueue


def test_r29_queue_survives_process_restart_and_keeps_order(tmp_path):
    path = str(tmp_path / "q.sqlite")
    queue = OutboxQueue(path)
    for index in range(300):
        queue.enqueue("t/readings", {"n": index}, START)
    queue.close()
    reopened = OutboxQueue(path)
    assert reopened.depth() == 300
    assert [p["n"] for _, _, p in reopened.pending(300)] == list(range(300))


def test_r29_purge_counts_unacked_older_than_7_days_and_survives_restart(tmp_path):
    path = str(tmp_path / "q.sqlite")
    queue = OutboxQueue(path)
    for index in range(5):
        queue.enqueue("t/event", {"n": index}, START)
    queue.enqueue("t/event", {"n": 99}, START + timedelta(days=7, hours=1))
    assert queue.purge(START + timedelta(days=7, hours=2)) == 5
    assert queue.purged_unacked_total() == 5 and queue.depth() == 1
    queue.close()
    assert OutboxQueue(path).purged_unacked_total() == 5


def test_r29_acked_rows_are_not_counted_as_lost(tmp_path):
    queue = OutboxQueue(str(tmp_path / "q.sqlite"))
    queue.enqueue("t/event", {"n": 1}, START)
    queue.ack(queue.pending()[0][0])
    assert queue.purge(START + timedelta(days=9)) == 1 and queue.purged_unacked_total() == 0


def test_r29_failed_attempt_is_recorded_for_backfill_marking(tmp_path):
    queue = OutboxQueue(str(tmp_path / "q.sqlite"))
    queue.enqueue("t/readings", {"n": 1}, START)
    message_id = queue.pending()[0][0]
    queue.mark_failed(message_id)
    assert queue.pending_rows()[0][4] == 1


def test_r31_check_message_rejects_reason_not_allowed_for_the_kind():
    gen = UuidV7Generator()
    body = {"readings": [{"ts": "2026-01-05T12:00:00Z", "values": {}}]}
    check_message("readings", build_message(gen, START, 1, "periodic", body))
    check_message("readings", build_message(gen, START, 1, "backfill", body))
    for reason in ("on_change", "on_demand"):
        with pytest.raises(ValueError, match="reason"):
            check_message("readings", build_message(gen, START, 1, reason, body))
    check_message("occupancy", build_message(gen, START, 1, "on_change", {"counts": []}))


def test_r31_check_message_rejects_forbidden_fields_and_bad_ids():
    gen = UuidV7Generator()
    message = build_message(gen, START, 1, "periodic", {"readings": []})
    with pytest.raises(ValueError, match="INV-06"):
        check_message("readings", {**message, "node_id": "x"})
    with pytest.raises(ValueError, match="UUIDv7"):
        check_message("readings", {**message, "msg_id": "no-es-uuid"})
    with pytest.raises(ValueError, match="faltan"):
        check_message("event", message)


def test_r31_traceparent_is_validated_and_ack_reason_on_demand_is_allowed():
    gen = UuidV7Generator()
    trace = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
    ack = build_message(
        gen,
        START,
        1,
        "on_demand",
        {"command_id": "x", "attempt": 1, "state": "received", "code": None, "detail": None},
        trace,
    )
    check_message("ack", ack)
    with pytest.raises(ValueError, match="traceparent"):
        check_message("ack", {**ack, "traceparent": "malo"})


def test_r31_token_bucket_allows_1_then_4_per_second():
    clock = StopClock()
    bucket = TokenBucket(clock)
    assert sum(bucket.try_take() for _ in range(15)) == 1
    clock._now += timedelta(seconds=1)
    assert sum(bucket.try_take() for _ in range(15)) == 1  # el relleno de 4/s no rebasa la capacidad 1
    clock._now += timedelta(seconds=60)
    assert sum(bucket.try_take() for _ in range(15)) == 1  # nunca acumula más que la capacidad


def test_r29_bucket_never_allows_more_than_5_messages_in_any_second():
    clock = StopClock()
    bucket = TokenBucket(clock)
    taken = []
    for _ in range(4000):  # se intenta publicar cada 10 ms durante 40 s
        if bucket.try_take():
            taken.append(clock.now())
        clock._now += timedelta(milliseconds=10)
    assert len(taken) >= 4 * 40  # el relleno sostiene 4 msg/s
    for index, moment in enumerate(taken):
        assert sum(1 for other in taken[index:] if other - moment < timedelta(seconds=1)) <= 5


def test_r31_batcher_groups_closed_minutes_on_the_grid_of_each_regime():
    batch = ReadingsBatcher()
    for index in range(5):
        batch.add(f"m{index}", {})
    at = START.replace(minute=5)  # múltiplo de 300 s
    assert not batch.due(START.replace(minute=3), False, 60, 300)  # en reposo solo cada 300 s
    assert batch.due(START.replace(minute=3), True, 60, 300)  # en horario activo, cada minuto
    assert batch.due(at, False, 60, 300)
    assert len(batch.take()) == 5 and not batch.due(at, False, 60, 300)


def test_r31_occupancy_level_ignores_missing_counts():
    assert occupancy_level(None, (10, 25)) is None
    assert [occupancy_level(n, (10, 25)) for n in (0, 9, 10, 24, 25, 90)] == [0, 0, 1, 1, 2, 2]


def test_r29_closed_minutes_waiting_for_their_group_survive_a_restart(tmp_path):
    path = str(tmp_path / "q.sqlite")
    queue = OutboxQueue(path)
    batch = ReadingsBatcher(queue)
    batch.add("2026-01-05T03:01:00Z", {"temperature": {"mean": 1.0, "min": 1.0, "max": 1.0, "n": 6}})
    queue.close()
    reopened = ReadingsBatcher(OutboxQueue(path))
    assert [m["ts"] for m in reopened.peek()] == ["2026-01-05T03:01:00Z"]
    reopened.commit(reopened.peek())
    assert ReadingsBatcher(OutboxQueue(path)).peek() == []


class AckDuringFlush(RecordingPublisher):
    """Al primer envío de datos llega una orden: su acuse se encola como prioritario a mitad del vaciado."""

    def __init__(self, clock, sender_box: list) -> None:
        super().__init__(clock)
        self.sender_box = sender_box

    async def publish(self, topic: str, payload: dict) -> bool:
        if topic.endswith("/readings") and not self.sender_box[1:]:
            self.sender_box.append("orden recibida")
            self.sender_box[0].enqueue_urgent("t/ack", {"state": "received"}, self.clock.now())
        return await super().publish(topic, payload)


def test_r29_inv01_ack_is_never_published_twice_by_fifo_and_urgent_paths(tmp_path):
    clock = StopClock()
    box: list = []
    publisher = AckDuringFlush(clock, box)
    queue = OutboxQueue(str(tmp_path / "q.sqlite"))
    sender = OutboxSender(queue, publisher, clock, timedelta(seconds=120))
    box.append(sender)
    for index in range(3):
        queue.enqueue("t/readings", {"n": index}, START)

    async def scenario() -> None:
        await sender.flush()  # el vaciado en orden alcanza la fila del acuse
        for _ in range(8):  # luego el bucle sigue dando pasos con fichas
            await sender.drain()
            await clock.sleep(0.25)

    asyncio.run(scenario())
    acks = [p for _, t, p in publisher.sent if t == "t/ack"]
    assert len(acks) == 1 and not sender.urgent and queue.depth() == 0
    queue.close()
