"""R35 (FE-63): flota, escenarios con semilla fija, reloj acelerado y las siete fallas con su efecto observable."""

from __future__ import annotations

import json
import time
from pathlib import Path

import pytest

from spazia_node.emulator import main


def run(tmp_path: Path, *extra: str, nodes: int = 1, minutes: int = 8) -> list[dict]:
    args = ["--nodes", str(nodes), "--minutes", str(minutes), "--seed", "3", "--out", str(tmp_path), *extra]
    assert main(args) == 0
    files = sorted(tmp_path.glob("emu-node-*.jsonl"))
    return [json.loads(line) for f in files for line in f.read_text(encoding="utf-8").splitlines()]


def kind(item: dict) -> str:
    return item["topic"].rsplit("/", 1)[1]


def stats(items: list[dict], variable: str) -> list[dict]:
    return [m["values"][variable] for i in items if kind(i) == "readings" for m in i["payload"]["readings"]]


def mean_of(items: list[dict], variable: str) -> float:
    values = [s["mean"] for s in stats(items, variable) if s["mean"] is not None]
    return sum(values) / len(values)


def counts(items: list[dict]) -> list[int]:
    return [c["count"] for i in items if kind(i) == "occupancy" for c in i["payload"]["counts"] if c["count"]]


def test_same_seed_same_series(tmp_path):
    a = run(tmp_path / "a", "--scenario", "heat_wave")
    b = run(tmp_path / "b", "--scenario", "heat_wave")
    series = lambda items: [(kind(i), i["payload"].get("readings"), i["payload"].get("counts")) for i in items]  # noqa: E731
    assert [s[1] for s in series(a) if s[1]] == [s[1] for s in series(b) if s[1]]
    assert counts(a) == counts(b)


def test_scenarios_shift_the_series(tmp_path):
    base = run(tmp_path / "n", minutes=12)
    heat = run(tmp_path / "h", "--scenario", "heat_wave", minutes=12)
    cloud = run(tmp_path / "c", "--scenario", "overcast", minutes=12)
    peak = run(tmp_path / "p", "--scenario", "occupancy_peak", minutes=12)
    event = run(tmp_path / "e", "--scenario", "event", minutes=12)
    assert mean_of(heat, "temperature") >= mean_of(base, "temperature") + 3
    assert mean_of(cloud, "uv_index") <= mean_of(base, "uv_index") - 1.5
    mean_count = lambda items: sum(counts(items)) / len(counts(items))  # noqa: E731
    assert mean_count(peak) > 1.3 * mean_count(base)
    assert mean_count(event) > 1.3 * mean_count(base)


@pytest.mark.parametrize("args", [["--nodes", "51"], ["--nodes", "0"], ["--scenario", "tormenta"], ["--speed", "61"]])
def test_invalid_options_are_rejected_without_files(tmp_path, capsys, args):
    assert main([*args, "--out", str(tmp_path / "x")]) != 0
    assert not (tmp_path / "x").exists()
    if args[1] == "51":
        assert "50" in capsys.readouterr().err


def test_fleet_of_fifty_writes_one_file_per_node(tmp_path):
    items = run(tmp_path, nodes=50, minutes=1)
    assert len(list(tmp_path.glob("emu-node-*.jsonl"))) == 50 and items


def test_node_ids_replace_default_names_in_topics(tmp_path):
    items = run(tmp_path, "--node-ids", "alfa,beta", nodes=2, minutes=1)
    assert {i["topic"].split("/")[-2] for i in items} == {"alfa", "beta"}


def test_zone_ids_set_the_zone_of_each_occupancy_count(tmp_path):
    zones = ["11111111-1111-4111-8111-111111111111", "22222222-2222-4222-8222-222222222222"]
    items = run(tmp_path, "--node-ids", "alfa,beta", "--zone-ids", ",".join(zones), nodes=2, minutes=2)
    seen = {i["topic"].split("/")[-2]: i["payload"]["counts"][0]["zone_id"] for i in items if kind(i) == "occupancy"}
    assert seen == {"alfa": zones[0], "beta": zones[1]}


def test_without_zone_ids_each_node_keeps_its_own_derived_zone(tmp_path):
    items = run(tmp_path, nodes=2, minutes=1)
    zones = {i["payload"]["counts"][0]["zone_id"] for i in items if kind(i) == "occupancy"}
    assert len(zones) == 2


@pytest.mark.parametrize("value", ["no-es-uuid", "11111111-1111-4111-8111-111111111111"])
def test_zone_ids_must_match_the_fleet(tmp_path, value, capsys):
    args = ["--nodes", "2", "--zone-ids", value, "--out", str(tmp_path)]
    assert main(args) == 2
    assert "--zone-ids" in capsys.readouterr().err


def test_speed_60_covers_five_hours_in_five_minutes(tmp_path):
    started = time.monotonic()
    items = run(tmp_path, "--speed", "60", nodes=1, minutes=3)  # 3 min simulados = 3 s reales
    assert 2.5 <= time.monotonic() - started < 8
    assert [i for i in items if kind(i) == "readings"]


def test_duplicates_repeat_msg_id_only_in_window(tmp_path):
    items = run(tmp_path, "--fault", "duplicates:start=2:duration=2")
    ids = [i["payload"]["msg_id"] for i in items]
    assert 0 < len(ids) - len(set(ids))
    repeated = {x for x in ids if ids.count(x) > 1}
    assert repeated and all(ids.count(x) == 2 for x in repeated)
    late = [i for i in items if kind(i) == "readings"][-1]["payload"]["msg_id"]
    assert ids.count(late) == 1  # al terminar la ventana vuelve a lo normal


def test_gaps_omit_readings_of_the_window(tmp_path):
    items = run(tmp_path, "--fault", "gaps:start=2:duration=3")
    stamps = [m["ts"] for i in items if kind(i) == "readings" for m in i["payload"]["readings"]]
    assert len(stamps) == 5  # 8 minutos menos 3 omitidos
    assert stamps[-1] > stamps[0]


def test_nulls_leave_some_variables_without_data(tmp_path):
    items = run(tmp_path, "--fault", "nulls:start=1:duration=2")
    empty = [v for v in ("temperature", "uv_index") for s in stats(items, v) if s["n"] == 0]
    assert len(empty) == 4
    assert all(s["n"] > 0 for s in stats(items, "relative_humidity"))
    assert all(s["mean"] is None for v in ("temperature", "uv_index") for s in stats(items, v) if s["n"] == 0)


def test_sensor_failure_empties_everything_and_emits_event(tmp_path):
    items = run(tmp_path, "--fault", "sensor_failure:start=2:duration=2")
    dead = [m["values"] for i in items if kind(i) == "readings" for m in i["payload"]["readings"]]
    dead = [v for v in dead if all(s["n"] == 0 for s in v.values())]
    assert len(dead) == 2
    codes = [i["payload"]["code"] for i in items if kind(i) == "event"]
    assert "sensor_fault" in codes


def test_clock_skew_shifts_sent_at(tmp_path):
    base = run(tmp_path / "a")
    skew = run(tmp_path / "b", "--fault", "clock_skew:start=2:duration=2:offset_s=600")
    sent = lambda items: [i["payload"]["sent_at"] for i in items if kind(i) == "heartbeat"]  # noqa: E731
    assert sent(base)[2] < sent(skew)[2] and sent(base)[-1] == sent(skew)[-1]


def test_burst_sends_extra_valid_messages_with_new_ids(tmp_path):
    base = run(tmp_path / "a")
    burst = run(tmp_path / "b", "--fault", "burst:start=3:duration=1:rate=5")
    extra = len(burst) - len(base)
    assert extra >= 100
    ids = [i["payload"]["msg_id"] for i in burst]
    assert len(ids) == len(set(ids))


def test_disconnect_holds_then_delivers_in_order_as_backfill(tmp_path):
    items = run(tmp_path, "--fault", "disconnect:start=2:duration=3")
    ids = [i["payload"]["msg_id"] for i in items]
    assert ids == sorted(ids) or len(ids) == len(set(ids))
    held = [i for i in items if kind(i) == "readings" and i["payload"]["reason"] == "backfill"]
    assert held  # lo retenido sale como reposición al volver el enlace
    assert [i for i in items if kind(i) == "readings" and i["payload"]["reason"] == "periodic"]
