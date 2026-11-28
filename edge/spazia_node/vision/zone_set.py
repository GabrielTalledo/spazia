"""Conjunto de zonas del conteo recibido por el *Shadow* `zones` (FE-66, ADR-0024 P1, contrato zone-set/1).

El nodo valida el documento (incluida la paridad de `polygon_px`, que JSON Schema no expresa), guarda en su directorio
de estado los últimos conjuntos válidos (solo números, nunca imágenes: INV-07) y cuenta con el de la versión pedida en
`vision.zones_version`; si esa versión aún no llegó, sigue con la anterior y la declara (sin hueco de datos).
"""

from __future__ import annotations

import json
import os
import re
from dataclasses import dataclass
from pathlib import Path

from .zones import MAX_ZONES, Zone

STATE_FILE = "zones.json"
KEEP_VERSIONS = 3  # la pedida, la anterior y una de margen si el Shadow `zones` llega antes que `config`
_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
_NAME = re.compile(r"^[a-z0-9_-]{1,40}$")
_KEYS = {"schema", "zones_version", "image_width_px", "zones"}
_ZONE_KEYS = {"zone_id", "name", "polygon_px"}


class ZoneSetError(ValueError):
    """Documento que no cumple zone-set/1; no se aplica ni se guarda."""


@dataclass(frozen=True)
class ZoneSet:
    version: int
    image_width_px: int
    zones: tuple[Zone, ...]


def _int(value: object, low: int, high: int | None = None) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and value >= low and (high is None or value <= high)


def _zone(item: object, width: int) -> Zone:
    if not isinstance(item, dict) or set(item) != _ZONE_KEYS:
        raise ZoneSetError("cada zona lleva exactamente zone_id, name y polygon_px")
    if not isinstance(item["zone_id"], str) or not _UUID.match(item["zone_id"]):
        raise ZoneSetError("zone_id no es un UUID")
    if not isinstance(item["name"], str) or not _NAME.match(item["name"]):
        raise ZoneSetError("nombre de zona inválido")
    flat = item["polygon_px"]
    if not isinstance(flat, list) or not 6 <= len(flat) <= 64 or len(flat) % 2:
        raise ZoneSetError(f"polygon_px de la zona {item['name']} debe tener de 3 a 32 pares x, y")
    if not all(_int(v, 0, 320) for v in flat):
        raise ZoneSetError(f"coordenada fuera de 0..320 en la zona {item['name']}")
    points = tuple((flat[i], flat[i + 1]) for i in range(0, len(flat), 2))
    return Zone(item["name"], points, True, width, item["zone_id"])


def parse_zone_set(doc: object) -> ZoneSet:
    """Valida zone-set/1 completo; lanza `ZoneSetError` con el motivo en español."""
    if not isinstance(doc, dict) or set(doc) != _KEYS or doc.get("schema") != "zone-set/1":
        raise ZoneSetError("el documento no es zone-set/1")
    if not _int(doc["zones_version"], 1):
        raise ZoneSetError("zones_version debe ser un entero ≥ 1")
    if not _int(doc["image_width_px"], 160, 320):
        raise ZoneSetError("image_width_px fuera de 160..320")
    zones = doc["zones"]
    if not isinstance(zones, list) or len(zones) > MAX_ZONES:
        raise ZoneSetError(f"zones debe ser una lista de hasta {MAX_ZONES} zonas")
    parsed = tuple(_zone(item, doc["image_width_px"]) for item in zones)
    if len({z.name for z in parsed}) != len(parsed) or len({z.zone_id for z in parsed}) != len(parsed):
        raise ZoneSetError("nombres o zone_id repetidos")
    return ZoneSet(doc["zones_version"], doc["image_width_px"], parsed)


class ZoneStore:
    """Últimos conjuntos válidos por versión, persistidos con escritura atómica en `state_dir/zones.json`."""

    def __init__(self, state_dir: Path | None) -> None:
        self.path = state_dir / STATE_FILE if state_dir is not None else None
        self._docs: dict[int, dict] = {}
        self._sets: dict[int, ZoneSet] = {}
        self._load()

    def _load(self) -> None:
        if self.path is None or not self.path.exists():
            return
        try:
            docs = json.loads(self.path.read_text(encoding="utf-8"))
            for doc in docs if isinstance(docs, list) else []:
                self._keep(doc, parse_zone_set(doc))
        except (OSError, ValueError):  # archivo ilegible: se espera el `get` del Shadow
            self._docs, self._sets = {}, {}

    def _keep(self, doc: dict, zone_set: ZoneSet) -> None:
        self._docs[zone_set.version], self._sets[zone_set.version] = doc, zone_set
        for old in sorted(self._sets)[:-KEEP_VERSIONS]:
            self._docs.pop(old)
            self._sets.pop(old)

    def latest(self) -> ZoneSet | None:
        return self._sets[max(self._sets)] if self._sets else None

    def put(self, doc: object) -> ZoneSet:
        """Valida, guarda y devuelve el conjunto; uno inválido lanza `ZoneSetError` y no toca lo guardado."""
        zone_set = parse_zone_set(doc)
        if self._docs.get(zone_set.version) == doc:
            return zone_set
        self._keep(dict(doc), zone_set)  # type: ignore[arg-type]
        if self.path is not None:
            tmp = self.path.with_suffix(".tmp")
            with tmp.open("w", encoding="utf-8") as handle:
                json.dump([self._docs[v] for v in sorted(self._docs)], handle, ensure_ascii=False)
                handle.flush()
                os.fsync(handle.fileno())
            os.replace(tmp, self.path)
        return zone_set

    def for_version(self, wanted: int | None) -> ZoneSet | None:
        """El conjunto de la versión pedida; si no llegó, el más reciente anterior a ella; si no, el último guardado."""
        if not self._sets:
            return None
        if wanted in self._sets:
            return self._sets[wanted]
        older = [v for v in self._sets if wanted is not None and v < wanted]
        return self._sets[max(older)] if older else self.latest()
