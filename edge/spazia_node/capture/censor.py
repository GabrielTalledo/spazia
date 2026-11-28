"""Censura de la imagen en el nodo (SPEC-024 R8, D-27, INV-07): reducción a ≤ 320 px, desenfoque global y bloques.

Orden: reducir (vecino más cercano, el desenfoque posterior suaviza), desenfocar todo el cuadro con un gaussiano
aproximado por tres cajas sucesivas y tapar cada caja detectada, ampliada en `box_padding_px`, con negro opaco.
Al final se comprueba que cada bloque quedó opaco; si no, la imagen no sale (`CensorError`).
"""

from __future__ import annotations

import math

from ..vision.frames import Detection, Frame

MAX_WIDTH_PX = 320
OPAQUE = (0, 0, 0)


class CensorError(RuntimeError):
    """No se pudo censurar: la imagen se descarta y el nodo responde `censor_failed`."""


def resize(frame: Frame, max_width: int) -> tuple[Frame, float]:
    """Cuadro con ancho ≤ `max_width` y su escala respecto del original (nunca amplía)."""
    if frame.width <= max_width:
        return Frame(frame.width, frame.height, bytearray(frame.pixels)), 1.0
    scale = max_width / frame.width
    width, height = max_width, max(1, round(frame.height * scale))
    src, out = frame.pixels, bytearray(width * height * 3)
    cols = [min(int(x / scale), frame.width - 1) * 3 for x in range(width)]
    for y in range(height):
        row = min(int(y / scale), frame.height - 1) * frame.width * 3
        base = y * width * 3
        for x, col in enumerate(cols):
            out[base + x * 3 : base + x * 3 + 3] = src[row + col : row + col + 3]
    return Frame(width, height, out), scale


def box_sizes(sigma: float, passes: int = 3) -> list[int]:
    """Radios de las cajas cuya sucesión aproxima un gaussiano de `sigma` (W. Jarosz, 2001)."""
    ideal = math.sqrt(12 * sigma * sigma / passes + 1)
    low = int(ideal) - (1 if int(ideal) % 2 == 0 else 0)
    high = low + 2
    m = round((12 * sigma * sigma - passes * low * low - 4 * passes * low - 3 * passes) / (-4 * low - 4))
    return [(low if i < m else high) // 2 for i in range(passes)]


def _box_line(values: list[int], radius: int) -> list[int]:
    """Media móvil de ventana 2r+1 con réplica del borde."""
    n, window = len(values), 2 * radius + 1
    total = values[0] * (radius + 1) + sum(values[min(i, n - 1)] for i in range(1, radius + 1))
    out = []
    for i in range(n):
        out.append(total // window)
        total += values[min(i + radius + 1, n - 1)] - values[max(i - radius, 0)]
    return out


def blur(frame: Frame, sigma: float) -> None:
    """Desenfoque gaussiano aproximado, en el lugar, canal por canal (horizontal y vertical)."""
    w, h, px = frame.width, frame.height, frame.pixels
    for radius in box_sizes(sigma):
        if radius < 1:
            continue
        for ch in range(3):
            for y in range(h):
                start = (y * w) * 3 + ch
                px[start : start + w * 3 : 3] = bytes(_box_line(list(px[start : start + w * 3 : 3]), radius))
            for x in range(w):
                col = slice(x * 3 + ch, None, w * 3)
                px[col] = bytes(_box_line(list(px[col]), radius))


def _scaled_box(box: Detection, scale: float, padding: int, width: int, height: int) -> tuple[int, int, int, int]:
    """Caja en el cuadro reducido, ampliada y recortada a los bordes: (x0, y0, x1, y1) con x1 e y1 exclusivos."""
    x0 = max(0, math.floor(box.x * scale) - padding)
    y0 = max(0, math.floor(box.y * scale) - padding)
    x1 = min(width, math.ceil((box.x + box.w) * scale) + padding)
    y1 = min(height, math.ceil((box.y + box.h) * scale) + padding)
    return x0, y0, x1, y1


def cover(frame: Frame, boxes: list[Detection], scale: float, padding: int) -> list[tuple[int, int, int, int]]:
    """Pinta cada caja opaca y devuelve las regiones tapadas."""
    regions = []
    fill = bytes(OPAQUE)
    for box in boxes:
        x0, y0, x1, y1 = _scaled_box(box, scale, padding, frame.width, frame.height)
        for y in range(y0, y1):
            start = (y * frame.width + x0) * 3
            frame.pixels[start : start + (x1 - x0) * 3] = fill * (x1 - x0)
        regions.append((x0, y0, x1, y1))
    return regions


def is_opaque(frame: Frame, region: tuple[int, int, int, int]) -> bool:
    x0, y0, x1, y1 = region
    fill = bytes(OPAQUE) * (x1 - x0)
    return all(frame.pixels[(y * frame.width + x0) * 3 : (y * frame.width + x1) * 3] == fill for y in range(y0, y1))


def censor(frame: Frame, boxes: list[Detection] | None, max_width: int, sigma: float, padding: int) -> Frame:
    """Imagen censurada lista para codificar; `boxes` nulo (detector caído) impide censurar."""
    if boxes is None:
        raise CensorError("sin detecciones no se sabe qué tapar")
    if frame.width <= 0 or frame.height <= 0 or len(frame.pixels) != frame.width * frame.height * 3:
        raise CensorError("cuadro inválido")
    out, scale = resize(frame, min(max_width, MAX_WIDTH_PX))
    blur(out, sigma)
    regions = cover(out, boxes, scale, padding)
    if not all(is_opaque(out, region) for region in regions):
        raise CensorError("una caja no quedó opaca")
    return out
