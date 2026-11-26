"""Autoprueba del arnés (sin red ni nube): estadística, cableado `iot` con un transporte en memoria, Shadow y órdenes.

Uso: python tools/measure/measurelib/selftest.py   (≈ 75 s). Los números de la parte estadística son sintéticos y
solo comprueban el código; no son mediciones.
"""
from __future__ import annotations

import asyncio
import csv
import json
import math
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import measurelib  # noqa: E402,F401
from measurelib import fleet_runner, stats  # noqa: E402
from spazia_node.transport.fake import FakeTransport  # noqa: E402


def check_stats() -> None:
    lo, hi = stats.wilson(0, 100)
    assert lo == 0 and 0.03 < hi < 0.04, (lo, hi)  # 0/100: cota superior de Wilson ≈ 3,7 %
    s = stats.summarize([float(x) for x in range(1, 201)], [x // 10 for x in range(200)], 600)
    assert s["n"] == 200 and 190 <= s["p95"] <= 191 and s["p95_lo"] <= s["p95"] <= s["p95_hi"], s
    assert stats.summarize([1.0, 2.0], None, 10)["flag"].startswith("n=2<20")
    assert math.isnan(stats.summarize([], None, 1)["p95"]) and stats.verdict(stats.summarize([]), 5) == "sin datos"
    assert stats.verdict(s, 150) == "no cumple" and stats.verdict(s, 191) == "cumple"
    again = stats.summarize([float(x) for x in range(1, 201)], [x // 10 for x in range(200)], 600)
    assert again == s, "con semilla fija el resultado debe repetirse"


async def check_iot() -> None:
    fake = FakeTransport()
    tmp = Path(tempfile.mkdtemp())
    args = fleet_runner._parser().parse_args(["--sink", "iot", "--nodes", "1", "--minutes", "1", "--no-align",
                                              "--out", str(tmp), "--node-ids", "selftest-01", "--env", "dev"])

    async def drive() -> None:
        await asyncio.sleep(3)
        assert fake.connected, "el enlace no conectó"
        delta = {"state": {"publishing": {"every_s": 45}}, "version": 2}
        await fake.deliver("$aws/things/selftest-01/shadow/name/config/update/delta", json.dumps(delta).encode())
        await asyncio.sleep(2)

    task = asyncio.ensure_future(drive())
    await fleet_runner.amain(args, transport_factory=lambda _nid: fake)
    await task
    topics = [t for t, _, _ in fake.published]
    assert any(t.endswith("/readings") for t in topics), topics
    assert any("shadow" in t and t.endswith("update") for t in topics), "no se publicó `reported` tras el delta"
    rows = list(csv.DictReader((tmp / "marks.csv").open(encoding="utf-8")))
    assert rows and all(len(r["trace"]) == 32 for r in rows if r["kind"] in ("readings", "occupancy", "heartbeat", "event", "ack"))
    assert all(json.loads(p).get("traceparent", "x") for t, p, _ in fake.published if t.endswith("/readings"))
    print(f"iot en memoria: {len(rows)} publicaciones registradas, reported tras delta: sí")


if __name__ == "__main__":
    check_stats()
    print("estadística: Wilson, bootstrap de bloques, banderas y semilla fija: ok")
    asyncio.run(check_iot())
    print("autoprueba: ok")
