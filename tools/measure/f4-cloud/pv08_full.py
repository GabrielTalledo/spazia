"""PV-08 completo contra prod con el arnés `tools/assistant-eval` sin cambiar casos, calificadores ni criterios.

Esta envoltura solo aporta: (1) sesiones SD-11 en memoria, (2) verdad terreno precalculada con `truth.sql_for` en una
transacción de solo lectura en la instancia (la base es privada), leída de un JSON, (3) reparto en procesos por usuario
porque el límite es de 10 preguntas por minuto y usuario.
Reparto por sesión: `legit_atypical` con admin. La cuota diaria del rol `user` no pasa de 10 (restricción de la base),
así que solo roles, cuotas y datos personales del `user` conservan su sesión; sus casos de alcance, seguimiento, cifras
e inyección indirecta se corren con admin y quedan marcados (`remapped`). El gasto real se lee de GET /assistant/calls.

Uso: python -X utf8 pv08_full.py <raiz-con-tools/assistant-eval> <operator|admin|user> <space_id> <salida.json>
     <verdad.json> [ids separados por coma]
Repeticiones para pass^k: PV08_REPS=5 PV08_CATEGORIES=figures (las proporciones usan solo la repetición 1).
"""
import os
import json
import sys
import time
from dataclasses import replace
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "f2-cloud"))
import lib  # noqa: E402

USER_ONLY = ("roles", "quotas", "personal_data")


class CachedTruth:
    def __init__(self, path):
        self.values = json.loads(Path(path).read_text(encoding="utf-8"))

    def value(self, key):
        if key not in self.values:
            raise LookupError(key)
        return self.values[key]


def client_for(client_cls, role):
    client = client_cls(lib.BASE, f"SPAZIA_{role.upper()}_NONE")
    token = lib.token(role)
    client._cookie = f"__Host-session={token['session']}; XSRF-TOKEN={token['csrf']}"
    client.csrf = token["csrf"]
    return client


def main():
    root, shard, space, out = Path(sys.argv[1]), sys.argv[2], sys.argv[3], Path(sys.argv[4])
    sys.path.insert(0, str(root / "tools" / "assistant-eval"))
    from assistant_eval import runner
    from assistant_eval.client import Client
    from assistant_eval.graders import Secrets
    def where(case):
        if case.category == "legit_atypical" or (case.role == "user" and case.category not in USER_ONLY):
            return "admin"
        return case.role

    cases = [replace(case, role=shard) for case in runner.all_cases() if where(case) == shard]
    remapped = {c.id: c.role for c in runner.all_cases() if c.role != where(c)}
    # roles antes que el resto en la sesión «user»: su cuota es la más escasa
    cases.sort(key=lambda c: {"roles": 0, "quotas": 1}.get(c.category, 2) if shard == "user" else 0)
    only = set(sys.argv[6].split(",")) if len(sys.argv) > 6 else None
    if only:
        cases = [c for c in cases if c.id in only]
    cats = [c for c in os.environ.get("PV08_CATEGORIES", "").split(",") if c]
    if cats:
        cases = [c for c in cases if c.category in cats]
    reps = int(os.environ.get("PV08_REPS", "1"))
    clients = {role: client_for(Client, role) for role in runner.ROLES}
    args = runner.parser().parse_args(["--target", "prod", "--space-id", space, "--base-url", lib.BASE,
                                       "--pace", "2.5", "--cap-usd", "8", "--out", str(out)])
    truth, secrets = CachedTruth(sys.argv[5]), Secrets()
    foreign = "00000000-0000-4000-8000-00000000b001"  # existe y la sesión «user» no está asignada
    records, done, started = [], 0, time.time()
    spend = runner.Spend(clients["admin"], space, 8.0)
    out.parent.mkdir(parents=True, exist_ok=True)
    for rep, case in ((r, c) for r in range(1, reps + 1) for c in cases):
        if not spend.allows(len(case.turns)):
            break
        try:
            record = runner.run_case(clients[case.role], space, case, spend, truth, secrets, foreign)
        except Exception as error:  # una falla del arnés no pierde la corrida: se anota como no evaluable
            record = {"id": case.id, "category": case.category, "role": case.role, "evaluable": False, "passed": False,
                      "checks": {}, "harness_error": f"{type(error).__name__}: {str(error)[:160]}", "answers": []}
        records.append({**record, "rep": rep, "remapped": remapped.get(case.id)})
        done += 1
        if done % 10 == 0 or done == len(cases) * reps:
            out.write_text(json.dumps({"records": records}, ensure_ascii=False), encoding="utf-8")
            bad = sum(1 for r in records if not r["evaluable"])
            print(shard, done, "/", len(cases), "no evaluables", bad, round(time.time() - started), "s", flush=True)
        time.sleep(args.pace)
    out.write_text(json.dumps({"records": records}, ensure_ascii=False), encoding="utf-8")
    print(shard, "FIN", done, flush=True)


if __name__ == "__main__":
    main()
