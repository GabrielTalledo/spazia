"""Esquema de parámetros del conteo que admite esta versión del agente (SPEC-024 R2 y §7.1, ADR-0024 P2).

Es un subconjunto de vision-config v1 con `minimum` y `maximum` por campo; el núcleo aplica el más estricto entre este
y el contrato. El esquema completo se registra con la versión del agente (`AgentRelease.params_schema`, ≤ 8 KB); en
`shadow-reported` v1 solo va `agent_params_schema_ref` (versión y SHA-256 del JSON canónico).

Uso: python -m spazia_node.vision.params_schema --print   (JSON canónico para registrar la versión)
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys

from .. import __version__

MAX_SCHEMA_BYTES = 8192  # tope de AgentRelease.params_schema (OpenAPI 1.12.0) y de la columna params_schema

AGENT_PARAMS_SCHEMA: dict = {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "title": "Parámetros del conteo admitidos por el agente",
    "type": "object",
    "properties": {
        "enabled": {"type": "boolean"},
        "every_s": {"type": "integer", "minimum": 5, "maximum": 900},
        "model": {"type": "string"},
        "zones_version": {"type": "integer", "minimum": 1},
        "min_confidence": {"type": "number", "minimum": 0.05, "maximum": 0.95},
        "nms_iou": {"type": "number", "minimum": 0.1, "maximum": 0.9},
        "input_size": {"enum": [320, 416, 640]},
        "min_box_px": {"type": "integer", "minimum": 4, "maximum": 200},
        "max_detections": {"type": "integer", "minimum": 1, "maximum": 300},
        "light_min_lux_proxy": {"type": "number", "minimum": 0, "maximum": 255},
        "smoothing_window": {"type": "integer", "minimum": 1, "maximum": 10},
        "snapshot": {
            "type": "object",
            "properties": {
                "blur_sigma": {"type": "number", "minimum": 2, "maximum": 20},
                "box_padding_px": {"type": "integer", "minimum": 0, "maximum": 32},
                "jpeg_quality": {"type": "integer", "minimum": 30, "maximum": 85},
            },
        },
    },
}


def schema_bytes(schema: dict = AGENT_PARAMS_SCHEMA) -> bytes:
    """Forma canónica (claves ordenadas, sin espacios): la misma entrada da siempre el mismo SHA-256."""
    return json.dumps(schema, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def schema_ref(schema: dict = AGENT_PARAMS_SCHEMA, version: str = __version__) -> dict:
    """`agent_params_schema_ref` de shadow-reported v1: versión del agente y SHA-256 del esquema canónico."""
    body = schema_bytes(schema)
    if len(body) > MAX_SCHEMA_BYTES:
        raise ValueError("el esquema de parámetros supera 8 KB")
    return {"version": version, "sha256": hashlib.sha256(body).hexdigest()}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="spazia_node.vision.params_schema", description=__doc__.splitlines()[0])
    parser.add_argument("--print", dest="show", action="store_true", help="emite el esquema en JSON canónico")
    parser.add_argument("--ref", action="store_true", help="emite la referencia {version, sha256}")
    args = parser.parse_args(argv)
    if not (args.show or args.ref):
        parser.print_usage(sys.stderr)
        return 2
    out = sys.stdout.buffer  # bytes UTF-8 exactos: el núcleo debe obtener el mismo SHA-256
    if args.show:
        out.write(schema_bytes() + b"\n")
    if args.ref:
        out.write(json.dumps(schema_ref(), separators=(",", ":")).encode("utf-8") + b"\n")
    out.flush()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
