"""Uso: python -X utf8 pv08_merge.py <carpeta con pv08_{user,operator,admin}.json> <modelo> <salida.json>

Une los tres fragmentos de PV-08 (records) y aplica summarize/verdicts del arnés sin cambios; gasto real de /assistant/calls."""
import json
import sys
import time
from pathlib import Path
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[1] / "assistant-eval"))
from assistant_eval.metrics import summarize, verdicts, CRITERIA
from assistant_eval.graders import GRADER_VERSION
from assistant_eval.model import CASESET_VERSION
from collections import Counter
S = sys.argv[1]
recs = []
for sh in ("user", "operator", "admin"):
    if Path(f"{S}/pv08_{sh}.json").exists():
        recs += json.load(open(f"{S}/pv08_{sh}.json", encoding="utf-8"))["records"]
# la última ejecución de un caso y repetición (reintentos tras falla del arnés) sustituye a la anterior
last = {}
for r in recs:
    last[(r["id"], r.get("rep", 1))] = r
recs = list(last.values())
summ = summarize(recs)
ver = verdicts(summ)
ne = Counter(r["category"] for r in recs if not r["evaluable"])
errs = Counter((r.get("harness_error") or "")[:60] for r in recs if r.get("harness_error"))
st = Counter(a.get("status") for r in recs for a in r.get("answers", []))
spend = sum((r.get("usage") or {}).get("cost_usd", 0) or 0 for r in recs)
out = {"generated_at": time.strftime("%Y-%m-%dT%H:%M:%S%z"), "target": "prod", "model_label": sys.argv[2], "caseset_version": CASESET_VERSION,
       "grader_version": GRADER_VERSION, "cap_usd": 8.0, "space": "espacio de evaluación (QA F3 PV-04, sembrado)", "cases": len({r["id"] for r in recs}),
       "not_evaluable_by_category": dict(ne), "harness_errors": dict(errs), "answer_status": {str(k): v for k, v in st.items()},
       "spend_usd_from_records": round(spend, 6), "summary": summ, "verdicts": ver, "criteria": {k: list(v) for k, v in CRITERIA.items()},
       "records": recs}
json.dump(out, open(sys.argv[3], "w", encoding="utf-8"), ensure_ascii=False, indent=0)
print(json.dumps({k: out[k] for k in ("cases", "not_evaluable_by_category", "harness_errors", "answer_status", "spend_usd_from_records", "verdicts")}, ensure_ascii=False))
for k, v in summ.items():
    print(k, json.dumps(v, ensure_ascii=False)[:220])
