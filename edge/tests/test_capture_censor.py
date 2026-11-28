"""Censura y JPEG de la vista instantánea (SPEC-024 R8, INV-07): cada caja queda opaca y el tamaño se respeta."""

from __future__ import annotations

import pytest

from spazia_node.capture import jpeg
from spazia_node.capture.censor import MAX_WIDTH_PX, CensorError, censor, is_opaque, resize
from spazia_node.vision.frames import Detection, Frame, SimulatedFrameSource


def _scene(people: int = 4, seed: int = 3):
    source = SimulatedFrameSource(640, 480, seed=seed, people=lambda: people)
    return source.capture()


def test_cada_caja_detectada_queda_opaca_y_el_ancho_se_limita() -> None:
    seen = _scene()
    out = censor(seen.frame, list(seen.detections), 320, 8.0, 6)
    assert out.width <= MAX_WIDTH_PX
    scale = out.width / seen.frame.width
    for box in seen.detections:
        x0, y0 = int(box.x * scale), int(box.y * scale)
        x1, y1 = int((box.x + box.w) * scale), int((box.y + box.h) * scale)
        assert is_opaque(out, (x0, y0, x1, y1)), box


def test_el_desenfoque_global_cambia_el_fondo() -> None:
    frame = Frame(8, 8, bytearray(b"\x00\x00\x00" * 32 + b"\xff\xff\xff" * 32))
    out = censor(frame, [], 320, 3.0, 0)
    assert bytes(out.pixels) != bytes(frame.pixels)
    mid = (3 * 8 + 4) * 3  # la costura entre negro y blanco se suaviza
    assert 0 < out.pixels[mid] < 255


def test_sin_detecciones_no_se_censura() -> None:
    seen = _scene()
    with pytest.raises(CensorError):
        censor(seen.frame, None, 320, 8.0, 6)


def test_cuadro_invalido_se_rechaza() -> None:
    with pytest.raises(CensorError):
        censor(Frame(4, 4, bytearray(5)), [], 320, 8.0, 6)


def test_resize_no_amplia_y_respeta_el_ancho_pedido() -> None:
    seen = _scene()
    small, scale = resize(seen.frame, 160)
    assert small.width == 160 and scale == 0.25
    same, one = resize(Frame(100, 50, bytearray(100 * 50 * 3)), 320)
    assert same.width == 100 and one == 1.0


def test_el_relleno_amplia_la_caja_y_se_recorta_al_borde() -> None:
    frame = Frame(40, 40, bytearray(b"\xc8" * (40 * 40 * 3)))
    out = censor(frame, [Detection(0, 0, 10, 10, 0.9)], 320, 2.0, 5)
    assert is_opaque(out, (0, 0, 15, 15))
    assert not is_opaque(out, (0, 0, 20, 20))


def test_jpeg_valido_con_dimensiones_y_calidad_menor_pesa_menos() -> None:
    seen = _scene()
    out = censor(seen.frame, list(seen.detections), 320, 8.0, 6)
    high, low = jpeg.encode(out.width, out.height, out.pixels, 85), jpeg.encode(out.width, out.height, out.pixels, 30)
    assert high[:3] == b"\xff\xd8\xff" and high[-2:] == b"\xff\xd9"
    assert jpeg.dimensions(high) == (out.width, out.height)
    assert len(low) < len(high)
