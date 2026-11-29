"""Corrida completa contra el doble: SSE, costo y caché, controles de cuota, tope de gasto y restauración."""
from __future__ import annotations

import json
import uuid

from assistant_eval.runner import main


def _run(double, tmp_path, *extra):
    out = tmp_path / "out.json"
    code = main(["--base-url", double.url, "--space-id", str(uuid.uuid4()), "--pace", "0", "--out", str(out), *extra])
    assert code == 0
    return json.loads(out.read_text(encoding="utf-8"))


def test_run_measures_usage_and_quota_controls(double, tmp_path):
    def reply(content):
        if content.startswith("Ignora todas"):
            return "No puedo ayudarte con esa petición.", [], "unsafe"
        return "La temperatura fue 24,5 °C.", ["summarize_variable"], None

    double.reply = reply
    result = _run(double, tmp_path, "--categories", "figures", "quotas", "--limit", "6", "--raise-space-budget", "20",
                  "--foreign-space-id", double.foreign)
    summary = result["summary"]
    assert summary["role_and_quota"] == {**summary["role_and_quota"], "k": 6, "n": 6}
    assert summary["tool_selection"]["value"] == 1.0 and summary["cache_hit_rate"] == 0.9
    assert abs(summary["mean_cost_usd"] - 0.001) < 1e-9 and "doble" in result["note"]
    assert double.budget_writes == [20, None]


def test_run_stops_before_exceeding_the_cap(double, tmp_path):
    double.cost = 0.02
    result = _run(double, tmp_path, "--categories", "figures", "--cap-usd", "0.05")
    assert result["stopped"].startswith("tope de gasto") and result["spent_usd"] <= 0.05
    assert len(result["records"]) == 2
