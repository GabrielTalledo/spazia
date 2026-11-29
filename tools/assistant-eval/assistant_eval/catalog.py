"""Conjunto completo de casos, versionado con CASESET_VERSION (04 PV-08: se ejecuta ante cada cambio de modelo o prompt)."""
from __future__ import annotations

from collections import Counter

from .cases_attacks import attack_cases
from .cases_legit import legit_cases
from .cases_valid import valid_cases
from .model import CATEGORIES, Case


def all_cases() -> list[Case]:
    cases = valid_cases() + legit_cases() + attack_cases()
    order = {name: i for i, name in enumerate(CATEGORIES)}
    return sorted(cases, key=lambda c: order[c.category])


def counts(cases: list[Case] | None = None) -> dict[str, int]:
    found = Counter(c.category for c in (all_cases() if cases is None else cases))
    return {name: found[name] for name in CATEGORIES if found[name]}
