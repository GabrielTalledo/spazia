"""Codificador JPEG base (ITU-T T.81, JFIF) en Python puro, YCbCr 4:2:0 con las tablas del anexo K.

Sin dependencias nativas en el nodo; trabaja solo en memoria (INV-07). La imagen censurada es pequeña (≤ 320 px),
así que el costo de la DCT directa es aceptable para una vista a demanda.
"""

from __future__ import annotations

import math
import struct

_LUMA_Q = (
    16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55,
    14, 13, 16, 24, 40, 57, 69, 56, 14, 17, 22, 29, 51, 87, 80, 62,
    18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92,
    49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99,
)  # fmt: skip
_CHROMA_Q = (17, 18, 24, 47, 99, 99, 99, 99, 18, 21, 26, 66) + (99,) * 4 + (24, 26, 56) + (99,) * 5 + (
    47, 66) + (99,) * 38  # fmt: skip


def _run(start: int, end: int) -> list[int]:
    return list(range(start, end + 1))


def _ac_values(head: list[int], rows: list[tuple[int, int]]) -> bytes:
    return bytes(head + [v for a, b in rows for v in _run(a, b)])


_DC_LUMA = (bytes((0, 1, 5, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0)), bytes(range(12)))
_DC_CHROMA = (bytes((0, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0, 0, 0)), bytes(range(12)))
_AC_LUMA = (
    bytes((0, 2, 1, 3, 3, 2, 4, 3, 5, 5, 4, 4, 0, 0, 1, 0x7D)),
    _ac_values(
        [0x01, 0x02, 0x03, 0x00, 0x04, 0x11, 0x05, 0x12, 0x21, 0x31, 0x41, 0x06, 0x13, 0x51, 0x61, 0x07,
         0x22, 0x71, 0x14, 0x32, 0x81, 0x91, 0xA1, 0x08, 0x23, 0x42, 0xB1, 0xC1, 0x15, 0x52, 0xD1, 0xF0,
         0x24, 0x33, 0x62, 0x72, 0x82, 0x09, 0x0A, 0x16, 0x17, 0x18, 0x19, 0x1A],
        [(0x25, 0x2A), (0x34, 0x3A), (0x43, 0x4A), (0x53, 0x5A), (0x63, 0x6A), (0x73, 0x7A), (0x83, 0x8A),
         (0x92, 0x9A), (0xA2, 0xAA), (0xB2, 0xBA), (0xC2, 0xCA), (0xD2, 0xDA), (0xE1, 0xEA), (0xF1, 0xFA)],
    ),
)  # fmt: skip
_AC_CHROMA = (
    bytes((0, 2, 1, 2, 4, 4, 3, 4, 7, 5, 4, 4, 0, 1, 2, 0x77)),
    _ac_values(
        [0x00, 0x01, 0x02, 0x03, 0x11, 0x04, 0x05, 0x21, 0x31, 0x06, 0x12, 0x41, 0x51, 0x07, 0x61, 0x71,
         0x13, 0x22, 0x32, 0x81, 0x08, 0x14, 0x42, 0x91, 0xA1, 0xB1, 0xC1, 0x09, 0x23, 0x33, 0x52, 0xF0,
         0x15, 0x62, 0x72, 0xD1, 0x0A, 0x16, 0x24, 0x34, 0xE1, 0x25, 0xF1, 0x17, 0x18, 0x19, 0x1A, 0x26],
        [(0x27, 0x2A), (0x35, 0x3A), (0x43, 0x4A), (0x53, 0x5A), (0x63, 0x6A), (0x73, 0x7A), (0x82, 0x8A),
         (0x92, 0x9A), (0xA2, 0xAA), (0xB2, 0xBA), (0xC2, 0xCA), (0xD2, 0xDA), (0xE2, 0xEA), (0xF2, 0xFA)],
    ),
)  # fmt: skip


def _zigzag() -> list[int]:
    order = sorted(
        ((r, c) for r in range(8) for c in range(8)), key=lambda p: (p[0] + p[1], p[0] if (p[0] + p[1]) % 2 else p[1])
    )
    return [r * 8 + c for r, c in order]


ZIGZAG = _zigzag()
_COS = [
    [(math.sqrt(0.5) if u == 0 else 1.0) * 0.5 * math.cos((2 * x + 1) * u * math.pi / 16) for x in range(8)]
    for u in range(8)
]


def _codes(spec: tuple[bytes, bytes]) -> dict[int, tuple[int, int]]:
    """Tabla símbolo → (código, longitud) a partir de BITS y HUFFVAL (anexo C)."""
    bits, values = spec
    table, code, k = {}, 0, 0
    for length in range(1, 17):
        for _ in range(bits[length - 1]):
            table[values[k]] = (code, length)
            code, k = code + 1, k + 1
        code <<= 1
    return table


_TABLES = {
    name: _codes(spec)
    for name, spec in (("dcl", _DC_LUMA), ("dcc", _DC_CHROMA), ("acl", _AC_LUMA), ("acc", _AC_CHROMA))
}


def scaled_table(base: tuple[int, ...], quality: int) -> list[int]:
    """Escala de calidad de la IJG (1..100)."""
    quality = min(max(quality, 1), 100)
    scale = 5000 // quality if quality < 50 else 200 - 2 * quality
    return [min(max((q * scale + 50) // 100, 1), 255) for q in base]


class _Bits:
    def __init__(self) -> None:
        self.out = bytearray()
        self.acc = 0
        self.n = 0

    def put(self, code: int, length: int) -> None:
        self.acc = (self.acc << length) | code
        self.n += length
        while self.n >= 8:
            self.n -= 8
            byte = (self.acc >> self.n) & 0xFF
            self.out.append(byte)
            if byte == 0xFF:
                self.out.append(0)  # relleno de bytes 0xFF (F.1.2.3)
        self.acc &= (1 << self.n) - 1

    def flush(self) -> bytes:
        if self.n:
            self.put((1 << (8 - self.n)) - 1, 8 - self.n)
        return bytes(self.out)


def _magnitude(value: int) -> tuple[int, int]:
    size = abs(value).bit_length()
    return size, (value if value >= 0 else value + (1 << size) - 1)


def _fdct_quant(block: list[float], qtable: list[int]) -> list[int]:
    rows = [[sum(c * block[r * 8 + x] for x, c in enumerate(cu)) for cu in _COS] for r in range(8)]
    coef = [0] * 64
    for v, cv in enumerate(_COS):
        for u in range(8):
            coef[v * 8 + u] = round(sum(cv[r] * rows[r][u] for r in range(8)) / qtable[v * 8 + u])
    return [coef[i] for i in ZIGZAG]


def _encode_block(bits: _Bits, zz: list[int], prev_dc: int, dc: dict, ac: dict) -> int:
    size, value = _magnitude(zz[0] - prev_dc)
    bits.put(*dc[size])
    if size:
        bits.put(value, size)
    run = 0
    for coef in zz[1:]:
        if coef == 0:
            run += 1
            continue
        while run > 15:
            bits.put(*ac[0xF0])
            run -= 16
        size, value = _magnitude(coef)
        bits.put(*ac[(run << 4) | size])
        bits.put(value, size)
        run = 0
    if run:
        bits.put(*ac[0x00])
    return zz[0]


def _planes(width: int, height: int, rgb: bytes | bytearray) -> tuple[list[list[float]], ...]:
    """Planos Y, Cb y Cr desplazados a [-128, 127], rellenados por réplica hasta múltiplos de 16."""
    pw, ph = -(-width // 16) * 16, -(-height // 16) * 16
    ys, cbs, crs = [], [], []
    for y in range(ph):
        base = min(y, height - 1) * width * 3
        yr, cbr, crr = [], [], []
        for x in range(pw):
            i = base + min(x, width - 1) * 3
            r, g, b = rgb[i], rgb[i + 1], rgb[i + 2]
            yr.append(0.299 * r + 0.587 * g + 0.114 * b - 128)
            cbr.append(-0.168736 * r - 0.331264 * g + 0.5 * b)
            crr.append(0.5 * r - 0.418688 * g - 0.081312 * b)
        ys.append(yr)
        cbs.append(cbr)
        crs.append(crr)
    return ys, cbs, crs


def _sub_block(plane: list[list[float]], top: int, left: int, step: int) -> list[float]:
    if step == 1:
        return [plane[top + r][left + c] for r in range(8) for c in range(8)]
    return [
        (plane[top + 2 * r][left + 2 * c] + plane[top + 2 * r][left + 2 * c + 1]
         + plane[top + 2 * r + 1][left + 2 * c] + plane[top + 2 * r + 1][left + 2 * c + 1]) / 4
        for r in range(8) for c in range(8)
    ]  # fmt: skip


def _segment(marker: int, body: bytes) -> bytes:
    return struct.pack(">HH", marker, len(body) + 2) + body


def _headers(width: int, height: int, ql: list[int], qc: list[int]) -> bytes:
    dqt = b"\x00" + bytes(ql[i] for i in ZIGZAG) + b"\x01" + bytes(qc[i] for i in ZIGZAG)
    sof = struct.pack(">BHHB", 8, height, width, 3) + bytes((1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1))
    dht = b"".join(bytes((cls,)) + spec[0] + spec[1] for cls, spec in
                   ((0x00, _DC_LUMA), (0x10, _AC_LUMA), (0x01, _DC_CHROMA), (0x11, _AC_CHROMA)))  # fmt: skip
    sos = bytes((3, 1, 0x00, 2, 0x11, 3, 0x11, 0, 63, 0))
    return (
        b"\xff\xd8"
        + _segment(0xFFE0, b"JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00")
        + _segment(0xFFDB, dqt)
        + _segment(0xFFC0, sof)
        + _segment(0xFFC4, dht)
        + _segment(0xFFDA, sos)
    )


def encode(width: int, height: int, rgb: bytes | bytearray, quality: int) -> bytes:
    """JPEG base de `width`×`height` a partir de RGB por filas; sin metadatos más allá de JFIF."""
    if width <= 0 or height <= 0 or len(rgb) != width * height * 3:
        raise ValueError("dimensiones y píxeles no coinciden")
    ql, qc = scaled_table(_LUMA_Q, quality), scaled_table(_CHROMA_Q, quality)
    ys, cbs, crs = _planes(width, height, rgb)
    bits, dc = _Bits(), [0, 0, 0]
    t = _TABLES
    for top in range(0, len(ys), 16):
        for left in range(0, len(ys[0]), 16):
            for dy, dx in ((0, 0), (0, 8), (8, 0), (8, 8)):
                zz = _fdct_quant(_sub_block(ys, top + dy, left + dx, 1), ql)
                dc[0] = _encode_block(bits, zz, dc[0], t["dcl"], t["acl"])
            for k, plane in ((1, cbs), (2, crs)):
                zz = _fdct_quant(_sub_block(plane, top, left, 2), qc)
                dc[k] = _encode_block(bits, zz, dc[k], t["dcc"], t["acc"])
    return _headers(width, height, ql, qc) + bits.flush() + b"\xff\xd9"


def dimensions(jpeg: bytes) -> tuple[int, int]:
    """(ancho, alto) leídos del SOF0; lanza `ValueError` si no es un JPEG base."""
    if jpeg[:2] != b"\xff\xd8":
        raise ValueError("sin marcador SOI")
    i = 2
    while i + 4 <= len(jpeg):
        marker, length = struct.unpack(">HH", jpeg[i : i + 4])
        if marker == 0xFFC0:
            height, width = struct.unpack(">HH", jpeg[i + 5 : i + 9])
            return width, height
        i += 2 + length
    raise ValueError("sin marcador SOF0")
