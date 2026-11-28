"""Lectura estricta de `model-manifest.v1` (SPEC-023 §2.1 A): el nodo repite las reglas del esquema.

Las claves repetidas se rechazan: dos lectores podrían interpretar distinto los mismos bytes firmados.
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass, fields

from .errors import DeployError

MAX_ARTIFACT_BYTES = 104_857_600
_NAME = re.compile(r"[a-z0-9_-]{1,40}")
_SEMVER = re.compile(r"([0-9]+)\.([0-9]+)\.([0-9]+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?")
_SHA256 = re.compile(r"[0-9a-f]{64}")
_TARGET = re.compile(r"env:(dev|prod)|node:[0-9a-f-]{36}")
_UTC = re.compile(r"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z")
_FORMATS = {"model": "ncnn", "agent": "agent_bundle"}


@dataclass(frozen=True)
class Manifest:
    v: int
    kind: str
    name: str
    version: str
    format: str
    size_bytes: int
    sha256: str
    min_agent_version: str
    target: str
    counter: int
    issued_at: str
    source_weights_sha256: str | None = None


def version_tuple(version: str) -> tuple:
    """Precedencia semver: una versión preliminar va antes que la definitiva del mismo número."""
    match = _SEMVER.fullmatch(version)
    if not match:
        raise ValueError(f"versión no válida: {version!r}")
    pre = match.group(4)
    parts = tuple((0, int(p), "") if p.isdigit() else (1, 0, p) for p in pre.split(".")) if pre else ()
    return (int(match[1]), int(match[2]), int(match[3]), 0 if pre else 1, parts)


def _unique(pairs: list[tuple[str, object]]) -> dict:
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("claves repetidas")
    return result


def _text(value: object, pattern: re.Pattern) -> bool:
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def _integer(value: object, low: int, high: int | None = None) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value >= low and (high is None or value <= high)


def _valid(data: dict) -> bool:
    names = {f.name for f in fields(Manifest)}
    if not isinstance(data, dict) or not set(data) <= names or not names - {"source_weights_sha256"} <= set(data):
        return False
    if data["kind"] not in _FORMATS or data["format"] != _FORMATS[data["kind"]]:
        return False
    if (data["kind"] == "model") != ("source_weights_sha256" in data):
        return False
    if "source_weights_sha256" in data and not _text(data["source_weights_sha256"], _SHA256):
        return False
    return (
        _integer(data["v"], 1, 1)
        and _text(data["name"], _NAME)
        and _text(data["version"], _SEMVER)
        and _text(data["min_agent_version"], _SEMVER)
        and _integer(data["size_bytes"], 1, MAX_ARTIFACT_BYTES)
        and _text(data["sha256"], _SHA256)
        and _text(data["target"], _TARGET)
        and _integer(data["counter"], 1)
        and _text(data["issued_at"], _UTC)
    )


def parse_manifest(raw: bytes) -> Manifest:
    try:
        data = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique)
        if not _valid(data):
            raise ValueError("fuera del esquema")
    except (ValueError, TypeError, KeyError, RecursionError) as error:
        raise DeployError("signature_invalid", "El manifiesto firmado no cumple model-manifest v1.") from error
    return Manifest(**data)
