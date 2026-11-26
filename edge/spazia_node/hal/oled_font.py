"""Tipografía 5x7 y búfer de 128x64 de la réplica de la pantalla OLED (02 §8.4, LOTE-F1-08 decisión 8)."""

from __future__ import annotations

import unicodedata

WIDTH = 128
HEIGHT = 64
CELL_W = 6  # 5 columnas de glifo y una de separación
LINE_H = 8
COLUMNS = WIDTH // CELL_W  # 21 caracteres por línea
LINES = HEIGHT // LINE_H  # 8 líneas

# ASCII 32..126, cinco columnas por glifo (bit 0 = fila superior), en hexadecimal.
_GLYPHS = (
    "0000000000 00005F0000 0007000700 147F147F14 242A7F2A12 2313086462 3649562050 0008070300 001C224100 0041221C00 "
    "2A1C7F1C2A 08083E0808 0080703000 0808080808 0000606000 2010080402 3E5149453E 00427F4000 7249494946 2141494D33 "
    "1814127F10 2745454539 3C4A494931 4121110907 3649494936 464949291E 0000140000 0040340000 0008142241 1414141414 "
    "0041221408 0201590906 3E415D594E 7C1211127C 7F49494936 3E41414122 7F4141413E 7F49494941 7F09090901 3E41415173 "
    "7F0808087F 00417F4100 2040413F01 7F08142241 7F40404040 7F021C027F 7F0408107F 3E4141413E 7F09090906 3E4151215E "
    "7F09192946 2649494932 03017F0103 3F4040403F 1F2040201F 3F4038403F 6314081463 0304780403 6159494D43 "
    "007F414141 0204081020 4141417F00 0402010204 4040404040 0003070800 2054547840 7F28444438 3844444428 384444287F "
    "3854545418 00087E0902 18A4A49C78 7F08040478 00447D4000 2040403D00 7F10284400 00417F4000 7C04780478 7C08040478 "
    "3844444438 FC18242418 18242418FC 7C08040408 4854545424 04043F4424 3C4040207C 1C2040201C 3C4030403C 4428102844 "
    "4C9090907C 4464544C44 0008364100 0000770000 0041360800 0201020402"
)
FONT = [bytes.fromhex(g) for g in _GLYPHS.split()]


def _plain(char: str) -> str:
    """Quita acentos (la OLED real solo trae ASCII); lo que no se pueda representar queda como «?»."""
    base = unicodedata.normalize("NFD", char)[0]
    return base if 32 <= ord(base) <= 126 else "?"


def render(lines: list[str]) -> bytes:
    """Búfer SSD1306 de 1024 bytes: 8 páginas de 128 columnas; el bit 0 de cada byte es la fila superior."""
    frame = bytearray(WIDTH * LINES)
    for row, text in enumerate(lines[:LINES]):
        for col, char in enumerate(text[:COLUMNS]):
            glyph = FONT[ord(_plain(char)) - 32]
            start = row * WIDTH + col * CELL_W
            frame[start : start + 5] = glyph
    return bytes(frame)
