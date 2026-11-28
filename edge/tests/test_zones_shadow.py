"""Escenarios del *Shadow* `zones`, conteo por zona, validación en partes y esquema de parámetros (FE-66, FE-69,
ADR-0024 P1 a P3, INV-03). Frontera S: publicador y cubo en memoria, fuente de cuadros simulada.
"""

from __future__ import annotations

import asyncio
import hashlib
import io
import json
import sys

import pytest
from sim import START, StopClock, contract_examples, validators

from spazia_node.capture.validation import PART_SAMPLES, ValidationService
from spazia_node.capture.zoned_count import zoned_counts
from spazia_node.commands import CommandError
from spazia_node.envelope import UuidV7Generator, build_message
from spazia_node.vision import params_schema
from spazia_node.vision.frames import SimulatedFrameSource
from spazia_node.vision.zone_set import ZoneSetError, ZoneStore
from spazia_node.vision.zones_shadow import ZonesShadow, zones_topic

THING = "0192f0a0-0000-7000-8000-0000000000cc"
SESSION = "0192f0a0-0000-7000-8000-0000000000aa"
CID = "0192f0a0-0000-7000-8000-0000000000dd"
VISION = {"enabled": True, "every_s": 60, "model": "yolo-n@1.0.0", "zones_version": 2}


def zone_doc(version: int, polygon: list[int] | None = None) -> dict:
    return {
        "schema": "zone-set/1",
        "zones_version": version,
        "image_width_px": 320,
        "zones": [
            {"zone_id": "0192f0a0-0000-7000-8000-000000000101", "name": "left",
             "polygon_px": [0, 0, 160, 0, 160, 240, 0, 240]},
            {"zone_id": "0192f0a0-0000-7000-8000-000000000102", "name": "right",
             "polygon_px": polygon or [160, 0, 320, 0, 320, 240, 160, 240]},
        ],
    }  # fmt: skip


class Publisher:
    def __init__(self) -> None:
        self.sent: list[tuple[str, dict]] = []

    async def publish(self, topic: str, payload: dict) -> bool:
        self.sent.append((topic, payload))
        return True


class Bucket:
    def try_take(self) -> bool:
        return True


def test_los_ejemplos_validos_del_contrato_se_aceptan(tmp_path):
    store = ZoneStore(tmp_path)
    for name, doc, valid in contract_examples("zone-set"):
        if valid:
            assert store.put(doc).version == doc["zones_version"], name


def test_el_conjunto_se_guarda_por_version_y_sobrevive_al_reinicio(tmp_path):
    store = ZoneStore(tmp_path)
    store.put(zone_doc(2))
    store.put(zone_doc(3))
    again = ZoneStore(tmp_path)
    assert again.latest().version == 3 and again.for_version(2).version == 2
    assert again.for_version(5).version == 3  # pedida aún no llegada: se cuenta con la anterior
    with pytest.raises(ZoneSetError):
        again.put(zone_doc(4, polygon=[0, 0, 10, 0, 10]))  # paridad
    assert again.latest().version == 3


def test_el_shadow_aplica_reporta_y_pide_get_ante_delta(tmp_path):
    publisher = Publisher()
    shadow = ZonesShadow(THING, ZoneStore(tmp_path), publisher, Bucket())

    async def go() -> None:
        await shadow.pump()
        await shadow.on_message(zones_topic(THING, "get/accepted"), json.dumps({"state": {"desired": zone_doc(2)}}))
        await shadow.on_message(zones_topic(THING, "update/delta"), b"{}")
        bad = {"state": {"desired": zone_doc(3, polygon=[0, 0, 999, 0, 10, 10])}}
        await shadow.on_message(zones_topic(THING, "get/accepted"), json.dumps(bad))

    asyncio.run(go())
    topics = [t.rsplit("/zones/", 1)[1] for t, _ in publisher.sent]
    assert topics == ["get", "update", "get"]
    assert publisher.sent[1][1] == {"state": {"reported": {"zones_version": 2}}}
    assert shadow.error and shadow.store.latest().version == 2  # el inválido no se aplica


def test_el_conteo_por_zona_lleva_confianza_y_valida_contra_occupancy(tmp_path):
    store = ZoneStore(tmp_path)
    store.put(zone_doc(2))
    source = SimulatedFrameSource(320, 240, seed=5, people=lambda: 6)
    entries = zoned_counts(source, lambda: VISION, store.for_version)()
    assert [e["zone_version"] for e in entries] == [2, 2] and sum(e["count"] for e in entries) > 0
    for entry in entries:
        assert (entry["confidence"] is None) == (entry["count"] == 0)
    common = {"ts": "2026-06-01T15:00:00Z", "age_s": 0, "model_version": VISION["model"]}  # lo agrega el agente
    body = {"counts": [{"seq": i, **common, **e} for i, e in enumerate(entries)]}
    message = build_message(UuidV7Generator(), START, 1, "periodic", body)
    validators(("occupancy",))["occupancy"].validate(message)
    source.camera_up = False
    skipped = zoned_counts(source, lambda: VISION, store.for_version)()
    assert all(e["count"] is None and e["confidence"] is None for e in skipped)


def test_la_validacion_va_en_partes_y_la_segunda_responde_busy(tmp_path):
    parts: list[dict] = []

    async def emit(body: dict) -> None:
        parts.append(body)

    source = SimulatedFrameSource(320, 240, seed=9, people=lambda: 2)
    service = ValidationService("dev", THING, StopClock(START), source, lambda: VISION, lambda _v: None, emit)
    params = {"session_id": SESSION, "duration_s": 360, "every_s": 5}  # 72 muestras

    async def go() -> None:
        await service.run(CID, params)
        with pytest.raises(CommandError) as err:
            await service.run(CID, params)
        assert err.value.code == "busy"
        await service.wait()

    asyncio.run(go())
    assert [(p["part"], p["parts"], len(p["samples"])) for p in parts] == [(1, 2, PART_SAMPLES), (2, 2, 12)]
    schema = validators(("validation",))["validation"]
    for body in parts:
        schema.validate(build_message(UuidV7Generator(), START, 1, "on_demand", body))


def test_la_cli_imprime_el_esquema_con_el_hash_de_la_referencia(monkeypatch):
    out = io.BytesIO()
    monkeypatch.setattr(sys, "stdout", io.TextIOWrapper(out, encoding="utf-8"))
    assert params_schema.main(["--print"]) == 0
    printed = out.getvalue().rstrip(b"\n")
    assert hashlib.sha256(printed).hexdigest() == params_schema.schema_ref()["sha256"]
    assert params_schema.main([]) == 2
