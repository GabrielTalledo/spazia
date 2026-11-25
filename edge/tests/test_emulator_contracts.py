"""C11 (R17, R18): la salida del emulador valida contra contracts/schemas; INV-03 e INV-06; controladores."""

from __future__ import annotations

import importlib.util
import json
import sys
from pathlib import Path

import pytest
from jsonschema import Draft202012Validator

from spazia_node.aggregator import MinuteAggregator
from spazia_node.config import NodeConfig
from spazia_node.emulator import main

HARNESS = Path(__file__).resolve().parents[2] / "contracts" / "harness"
KINDS = ("readings", "occupancy", "heartbeat", "event")
FORBIDDEN = {"space_id", "node_id", "kind", "received_at"}


def _load_harness():
    """Reutiliza `load_schemas` y `schema_for` del arnés de contratos sin duplicar su lógica."""
    sys.path.insert(0, str(HARNESS))
    try:
        spec = importlib.util.spec_from_file_location("contracts_harness_run", HARNESS / "run.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
    finally:
        sys.path.remove(str(HARNESS))
    return module


def _validators():
    harness = _load_harness()
    by_id, registry = harness.load_schemas()
    return {k: Draft202012Validator(harness.schema_for(k, by_id), registry=registry) for k in KINDS}


@pytest.fixture(scope="module")
def lines(tmp_path_factory):
    out = tmp_path_factory.mktemp("emu")
    assert main(["--nodes", "3", "--minutes", "5", "--seed", "7", "--out", str(out)]) == 0
    files = sorted(out.glob("*.jsonl"))
    assert len(files) == 3
    return [json.loads(line) for f in files for line in f.read_text(encoding="utf-8").splitlines()]


def test_all_messages_validate_and_have_no_forbidden_fields(lines):
    validators = _validators()
    seen = set()
    for item in lines:
        kind = item["topic"].rsplit("/", 1)[1]
        seen.add(kind)
        errors = list(validators[kind].iter_errors(item["payload"]))
        assert not errors, (kind, errors[:1])
        assert not FORBIDDEN & item["payload"].keys()
        assert item["topic"].startswith("$aws/rules/tesis_spazia_dev_ingest/v1/emu-node-")
    assert seen == set(KINDS)
    assert len({i["payload"]["msg_id"] for i in lines}) == len(lines)


def test_minutes_without_samples_carry_nulls_and_n_zero(lines):
    empty = []
    for item in lines:
        for minute in item["payload"].get("readings", []):
            for stat in minute["values"].values():
                if stat["n"] == 0:
                    empty.append(stat)
                else:
                    assert stat["mean"] is not None
    assert len(empty) == 3  # un minuto sin muestras de una variable por nodo
    assert all(s["mean"] is None and s["min"] is None and s["max"] is None for s in empty)


def test_skipped_count_is_null_not_zero(lines):
    counts = [c for i in lines for c in i["payload"].get("counts", [])]
    skipped = [c for c in counts if c["quality"] == "skipped"]
    assert skipped and all(c["count"] is None for c in skipped)


def test_aggregator_empty_minute_is_null():
    agg = MinuteAggregator(("temperature",))
    agg.add({"temperature": None})
    assert agg.close_minute()["temperature"] == {"mean": None, "min": None, "max": None, "n": 0}


def test_config_selects_controllers(tmp_path):
    path = tmp_path / "node.json"
    path.write_text(json.dumps({"controllers": {"display": "real"}, "queue_high": 50}), encoding="utf-8")
    config = NodeConfig.load(path)
    assert config.controllers["display"] == "real" and config.controllers["buzzer"] == "simulated"
    assert config.queue_high == 50
    path.write_text(json.dumps({"controllers": {"radar": "simulated"}}), encoding="utf-8")
    with pytest.raises(ValueError):
        NodeConfig.load(path)
