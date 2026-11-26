"""Estadística de 04 §4.1: mediana y p95 con IC 95 % por bootstrap de bloques y proporciones con Wilson."""
from __future__ import annotations

import math

import numpy as np

SEED = 20261126
BOOT = 10_000
SMALL_P95 = 20      # con n < 20 el p95 es prácticamente el máximo
FEW = 100           # con n < 100 el p95 descansa en pocos eventos (04 PV-01)


def wilson(k: int, n: int, z: float = 1.96) -> tuple[float, float]:
    """Intervalo de Wilson (Ecuación 4.2) para k éxitos en n; (nan, nan) sin muestra."""
    if n <= 0:
        return (math.nan, math.nan)
    p = k / n
    d = 1 + z * z / n
    c = p + z * z / (2 * n)
    h = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n))
    return ((c - h) / d, (c + h) / d)


def block_bootstrap(values, blocks, q: float, boot: int = BOOT, seed: int = SEED) -> tuple[float, float]:
    """IC 95 % del percentil q por remuestreo de bloques (las muestras de edad están autocorrelacionadas)."""
    v = np.asarray(values, float)
    b = np.asarray(blocks)
    if v.size == 0:
        return (math.nan, math.nan)
    groups = [v[b == k] for k in np.unique(b)]
    rng = np.random.default_rng(seed)
    idx = rng.integers(0, len(groups), size=(boot, len(groups)))
    est = np.empty(boot)
    for i in range(boot):
        est[i] = np.percentile(np.concatenate([groups[j] for j in idx[i]]), q)
    return (float(np.percentile(est, 2.5)), float(np.percentile(est, 97.5)))


def summarize(values, blocks=None, duration_s: float | None = None) -> dict:
    """n, p50 y p95 con IC; `flag` señala las muestras pequeñas. `bound` es el límite desfavorable del p95."""
    v = np.asarray([x for x in values if x is not None and not (isinstance(x, float) and math.isnan(x))], float)
    n = int(v.size)
    out = {"n": n, "duration_s": duration_s, "p50": math.nan, "p95": math.nan, "p50_lo": math.nan, "p50_hi": math.nan,
           "p95_lo": math.nan, "p95_hi": math.nan, "bound": math.nan, "flag": "sin datos" if n == 0 else ""}
    if n == 0:
        return out
    bl = np.arange(n) if blocks is None else np.asarray(list(blocks))[: n]
    out["p50"], out["p95"] = float(np.percentile(v, 50)), float(np.percentile(v, 95))
    out["p50_lo"], out["p50_hi"] = block_bootstrap(v, bl, 50)
    out["p95_lo"], out["p95_hi"] = block_bootstrap(v, bl, 95)
    out["bound"] = out["p95_hi"] if n < 30 else out["p95"]  # cota desfavorable con muestra pequeña (04 §4.1)
    if n < SMALL_P95:
        out["flag"] = f"n={n}<{SMALL_P95}: p95 ~ máximo, solo indicativo"
    elif n < FEW:
        out["flag"] = f"n={n}<{FEW}: p95 con pocas muestras"
    return out


def verdict(stat: dict, limit: float) -> str:
    """Regla de decisión: p95 (o su cota con n < 30) frente al criterio; nunca se ajusta el criterio."""
    if stat["n"] == 0:
        return "sin datos"
    return "cumple" if stat["bound"] <= limit else "no cumple"
