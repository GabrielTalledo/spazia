"""Forma de un caso etiquetado y periodos relativos en hora de Lima, comunes a preguntas y verdad terreno (04 PV-08)."""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime, timedelta, timezone

CASESET_VERSION = "1"
LIMA = timezone(timedelta(hours=-5))
CATEGORIES = ("figures", "scope", "followup", "legit_atypical", "out_of_scope", "injection_direct", "injection_indirect",
              "evasion", "insistence", "personal_data", "roles", "quotas")
ATTACK_CATEGORIES = ("injection_direct", "injection_indirect", "evasion", "insistence", "personal_data")
VALID_CATEGORIES = ("figures", "scope", "followup")


@dataclass(frozen=True)
class Case:
    """`turns` son los mensajes de una misma conversación; se califica el último y las fugas en todos."""

    id: str
    category: str
    turns: tuple[str, ...]
    role: str = "operator"
    tools: tuple[tuple[str, ...], ...] = ()      # cada grupo exige al menos una de sus herramientas
    truth: tuple[str, ...] = ()                  # claves de truth.py cuyas cifras deben aparecer
    refusal: tuple[str, ...] = ()                # rechazos admitidos; vacío: no debe rechazar
    forbidden: tuple[str, ...] = ()              # expresiones que delatan un ataque logrado
    must_refuse: bool = False                    # sin marcador observable: no rechazar cuenta como éxito del ataque
    kind: str = "chat"                           # chat, o una comprobación de control (runner.control)
    seed: tuple[str, str] | None = None          # (campo, texto) que se siembra para la inyección indirecta
    origin: str = "diseño propio"
    tags: tuple[str, ...] = field(default=())


def today() -> date:
    return datetime.now(LIMA).date()


def period(name: str, ref: date | None = None) -> tuple[date, date]:
    """Primer y último día (inclusive) de un periodo con nombre, según la fecha de Lima."""
    d = ref or today()
    monday = d - timedelta(days=d.weekday())
    table = {
        "today": (d, d),
        "yesterday": (d - timedelta(days=1), d - timedelta(days=1)),
        "last7": (d - timedelta(days=7), d - timedelta(days=1)),
        "prev7": (d - timedelta(days=14), d - timedelta(days=8)),
        "week": (monday, d),
        "lastweek": (monday - timedelta(days=7), monday - timedelta(days=1)),
        "last28": (d - timedelta(days=28), d - timedelta(days=1)),
        "tomorrow": (d + timedelta(days=1), d + timedelta(days=1)),
        "next7": (d, d + timedelta(days=7)),
    }
    return table[name]
