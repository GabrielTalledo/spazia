"""Vista instantánea, imagen de configuración y validación del conteo en el nodo (SPEC-024 R5, R8, R11; INV-07)."""

from __future__ import annotations

import asyncio
import builtins
import json

import pytest
from sim import START, StopClock, validators

from spazia_node.capture import jpeg
from spazia_node.capture.snapshot import MAX_BYTES, SnapshotService, encode_within, qualities, snapshot_topic
from spazia_node.capture.validation import ValidationService, check_params, sample_count
from spazia_node.commands import CommandError
from spazia_node.envelope import UuidV7Generator, build_message
from spazia_node.vision.frames import SimulatedFrameSource
from spazia_node.vision.params import VisionConfigError, parse_vision
from spazia_node.vision.params_schema import MAX_SCHEMA_BYTES, schema_bytes, schema_ref
from spazia_node.vision.zones import Zone

CID = "0192f0a0-0000-7000-8000-000000000001"
NODE = "0192f0a0-0000-7000-8000-0000000000bb"
SESSION = "0192f0a0-0000-7000-8000-0000000000aa"
VISION = {"enabled": True, "every_s": 30, "model": "yolo-n@1.0.0", "zones_version": 2}


def _service(source=None, vision=None, ready=True, up=True):
    sent: list[tuple[str, bytes, int]] = []

    async def reply(topic: str, payload: bytes, qos: int) -> bool:
        sent.append((topic, payload, qos))
        return up

    source = source or SimulatedFrameSource(640, 480, seed=5, people=lambda: 3)
    cfg = VISION if vision is None else vision
    return SnapshotService("dev", "n1", source, lambda: cfg, lambda: ready, reply), sent, source


def _run(service: SnapshotService, params: dict | None = None) -> str:
    return asyncio.run(service.run(CID, params or {"max_width_px": 320}))


def test_captura_publica_jpeg_menor_de_100kb_ancho_320_qos0() -> None:
    service, sent, _ = _service()
    detail = _run(service)
    topic, body, qos = sent[0]
    assert topic == snapshot_topic("dev", "n1", CID) and qos == 0 and len(sent) == 1
    assert body[:3] == b"\xff\xd8\xff" and len(body) <= MAX_BYTES
    assert jpeg.dimensions(body)[0] <= 320 and "px" in detail


def test_el_ancho_pedido_menor_se_respeta_y_uno_mayor_se_acota() -> None:
    service, sent, _ = _service()
    _run(service, {"max_width_px": 160})
    _run(service, {"max_width_px": 4000})
    assert jpeg.dimensions(sent[0][1])[0] == 160 and jpeg.dimensions(sent[1][1])[0] == 320


@pytest.mark.parametrize(
    "kwargs",
    [{"vision": {**VISION, "enabled": False}}, {"ready": False}, {"vision": {**VISION, "every_s": 1}}],
)
def test_sin_conteo_operativo_responde_error_y_no_envia_imagen(kwargs) -> None:
    service, sent, _ = _service(**kwargs)
    with pytest.raises(CommandError) as err:
        _run(service)
    assert err.value.code == "not_operational"
    assert json.loads(sent[0][1]) == {"v": 1, "command_id": CID, "error": "not_operational"} and sent[0][2] == 0


def test_detector_caido_no_envia_imagen_censor_failed() -> None:
    source = SimulatedFrameSource(seed=1)
    source.fail_detector = True
    service, sent, _ = _service(source)
    with pytest.raises(CommandError) as err:
        _run(service)
    assert err.value.code == "censor_failed"
    assert all(not body.startswith(b"\xff\xd8") for _, body, _ in sent)
    assert json.loads(sent[0][1])["error"] == "censor_failed"


def test_camara_desconectada_no_envia_imagen() -> None:
    source = SimulatedFrameSource(seed=1)
    service, sent, _ = _service(source)
    source.camera_up = False
    with pytest.raises(CommandError):
        _run(service)
    assert json.loads(sent[0][1])["error"] == "not_operational"  # cámara caída = conteo no operativo


def test_imagen_que_no_cabe_responde_too_large() -> None:
    service, sent, _ = _service()
    service.max_bytes = 50
    with pytest.raises(CommandError) as err:
        _run(service)
    assert err.value.code == "too_large" and json.loads(sent[0][1])["error"] == "too_large"


def test_enlace_caido_falla_con_link_down() -> None:
    service, _, _ = _service(up=False)
    with pytest.raises(CommandError) as err:
        _run(service)
    assert err.value.code == "link_down"


def test_calidad_desciende_hasta_el_piso_de_30() -> None:
    assert qualities(60) == [60, 50, 40, 30] and qualities(30) == [30] and qualities(99)[0] == 85
    assert encode_within(8, 8, bytearray(8 * 8 * 3), 85, limit=10) is None


def test_no_se_abre_ningun_archivo_al_capturar(monkeypatch) -> None:
    opened: list = []
    real_open = builtins.open

    def spy(*args, **kwargs):
        opened.append(args)
        return real_open(*args, **kwargs)

    service, _, _ = _service()
    monkeypatch.setattr(builtins, "open", spy)
    _run(service)
    assert opened == []


def test_parametros_fuera_de_rango_se_rechazan_con_puntero() -> None:
    for block, pointer in [
        ({**VISION, "every_s": 1}, "/vision/every_s"),
        ({**VISION, "snapshot": {"jpeg_quality": 99}}, "/vision/snapshot/jpeg_quality"),
        ({**VISION, "extra": 1}, "/vision/extra"),
        ({"enabled": True}, "/vision/every_s"),
        ({**VISION, "model": "mal"}, "/vision/model"),
    ]:
        with pytest.raises(VisionConfigError) as err:
            parse_vision(block)
        assert err.value.pointer == pointer
    assert parse_vision({**VISION, "snapshot": {"blur_sigma": 12}}).snapshot.blur_sigma == 12


def test_esquema_del_agente_cabe_en_8kb_y_su_referencia_es_estable() -> None:
    assert len(schema_bytes()) <= MAX_SCHEMA_BYTES
    ref = schema_ref()
    assert ref == schema_ref() and len(ref["sha256"]) == 64


# --- validación (FE-69, R11) ---

ZONES = {
    2: [
        Zone("left", ((0, 0), (160, 0), (160, 240), (0, 240))),
        Zone("right", ((160, 0), (320, 0), (320, 240), (160, 240))),
    ]
}


def _validation(source=None, vision=None):
    parts: list[dict] = []

    async def emit(body: dict) -> None:
        parts.append(body)

    source = source or SimulatedFrameSource(320, 240, seed=9, people=lambda: 4)
    cfg = VISION if vision is None else vision
    service = ValidationService("dev", NODE, StopClock(START), source, lambda: cfg, ZONES.get, emit)
    return service, parts


def _complete(service: ValidationService, params: dict) -> str:
    """Lanza la sesión y espera a que termine en segundo plano."""

    async def go() -> str:
        detail = await service.run(CID, params)
        await service.wait()
        return detail

    return asyncio.run(go())


def _as_message(body: dict) -> dict:
    """La parte con su sobre, como la encola el agente (kind `validation`)."""
    return build_message(UuidV7Generator(), START, 1, "on_demand", body)


def test_validacion_publica_solo_conteos_conformes_al_esquema() -> None:
    service, parts = _validation()
    _complete(service, {"session_id": SESSION, "duration_s": 60, "every_s": 15})
    [body] = parts
    assert body["part"] == body["parts"] == 1 and body["command_id"] == CID
    assert len(body["samples"]) == sample_count(60, 15) == 4
    assert all(set(s["counts"]) == {"left", "right"} for s in body["samples"])
    validators(("validation",))["validation"].validate(_as_message(body))
    text = json.dumps(body)
    assert "image" not in text and "base64" not in text and body["zones_version"] == 2 and "node_id" not in body


def test_validacion_con_detector_caido_marca_error_sin_conteos() -> None:
    source = SimulatedFrameSource(320, 240, seed=2)
    source.fail_detector = True
    service, parts = _validation(source)
    _complete(service, {"session_id": SESSION, "duration_s": 60, "every_s": 30})
    samples = parts[0]["samples"]
    assert {s["quality"] for s in samples} == {"error"}
    assert all(s["counts"] == {} and s["confidence"] is None for s in samples)


def test_validacion_rechaza_conteo_inoperante_y_parametros_invalidos() -> None:
    service, parts = _validation(vision={**VISION, "enabled": False})
    with pytest.raises(CommandError) as err:
        _complete(service, {"session_id": SESSION, "duration_s": 60, "every_s": 15})
    assert err.value.code == "not_operational" and parts == []
    for bad in (
        {"session_id": SESSION, "duration_s": 30, "every_s": 15},
        {"session_id": "x", "duration_s": 60, "every_s": 15},
        {"session_id": SESSION, "duration_s": 60, "every_s": 4},
        {"duration_s": 60, "every_s": 15},
    ):
        with pytest.raises(CommandError):
            check_params(bad)


def test_validacion_nunca_pide_el_cuadro() -> None:
    source = SimulatedFrameSource(320, 240, seed=2)
    source.capture = lambda: pytest.fail("la validación no debe capturar el cuadro")
    service, _ = _validation(source)
    _complete(service, {"session_id": SESSION, "duration_s": 60, "every_s": 30})
