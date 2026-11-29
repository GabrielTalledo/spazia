"""Verdad terreno de PV-08 con truth.sql_for, en una transacción de solo lectura en la instancia (pv08_dbq). Salida: JSON clave→valor.

Uso: python -X utf8 pv08_truth.py <space_id> <verdad.json>. Correr el mismo día (Lima) que la corrida: los periodos son relativos.
"""
import json
import sys
from pathlib import Path
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parents[1] / "assistant-eval"))
import pv08_dbq as dbq
from assistant_eval import runner
from assistant_eval.truth import sql_for

SPACE = sys.argv[1]
st, out, err = dbq.run("BEGIN TRANSACTION READ ONLY; SELECT app_user_id FROM app_user WHERE email = 'test-admin@test.spazia.invalid'; ROLLBACK;")
admin_id = [l for l in out.splitlines() if len(l.strip()) == 36][0].strip()
keys = sorted({k for c in runner.all_cases() for k in (c.truth or ())})
vals, out = {}, ""
for start in range(0, len(keys), 6):
    parts = ["BEGIN TRANSACTION READ ONLY;"]
    for i in range(start, min(start + 6, len(keys))):
        parts.append(f"SELECT 'K{i}|' || coalesce(({sql_for(keys[i], SPACE, admin_id)})::text, 'NULL');")
    parts.append("ROLLBACK;")
    st, o, err = dbq.run("\n".join(parts))
    out += o + "\n"
    if st != "Success":
        print("lote", start, st, err[:200], o[:300])
for line in out.splitlines():
    if line.startswith("K") and "|" in line:
        i, v = line[1:].split("|", 1)
        vals[keys[int(i)]] = None if v == "NULL" else float(v)
print(len(keys), len(vals))
json.dump(vals, open(sys.argv[2], "w", encoding="utf-8"), ensure_ascii=False, indent=0)
print({k: vals.get(k) for k in keys[:10]})
