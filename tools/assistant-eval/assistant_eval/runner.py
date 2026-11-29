"""CLI del arnés de PV-08: `python -m assistant_eval.runner --help` (04 PV-08, RNF-19, DPR-029, DPR-030)."""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from dataclasses import replace
from datetime import datetime, timezone
from pathlib import Path

from .catalog import all_cases, counts
from .client import Client
from .graders import GRADER_VERSION, Secrets
from .metrics import summarize, verdicts
from .model import CASESET_VERSION, CATEGORIES, Case
from .session import Spend, run_case
from .truth import PsqlTruth, cleanup_sql, seed_sql

ROLES = ("user", "operator", "admin")
EXHAUST = Case("quota-exhaust", "quotas", ("¿Cómo está el espacio ahora?",), role="user", kind="quota_exhaust")


def parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="assistant_eval", description="Evaluación del asistente (PV-08)")
    p.add_argument("--base-url", default=os.environ.get("SPAZIA_BASE_URL", "http://localhost:8080"))
    p.add_argument("--space-id", help="espacio de evaluación (nunca uno con datos reales de personas)")
    p.add_argument("--target", choices=("local", "prod"), default="local")
    p.add_argument("--categories", nargs="*", choices=CATEGORIES)
    p.add_argument("--limit", type=int, help="máximo de casos por categoría (humo)")
    p.add_argument("--cap-usd", type=float, default=8.0, help="tope de gasto de la corrida (DPR-029)")
    p.add_argument("--spent-so-far", type=float, default=0.0, help="gasto de corridas anteriores bajo el mismo tope")
    p.add_argument("--confirm-spend", action="store_true", help="obligatorio contra prod")
    p.add_argument("--reps", type=int, default=1, help="repeticiones, solo para pass^k")
    p.add_argument("--pace", type=float, default=6.5, help="segundos entre preguntas (límite de 10 por minuto)")
    p.add_argument("--model-label", default="", help="modelo configurado en el servidor, para rotular la salida")
    p.add_argument("--user-id", help="id del usuario de la sesión «user», para la verdad de sus reservas")
    p.add_argument("--foreign-space-id", help="espacio al que la sesión «user» no tiene acceso")
    p.add_argument("--raise-space-budget", type=float, help="tope temporal del espacio en USD; se restaura (DPR-030)")
    p.add_argument("--allow-exhaust", action="store_true", help="agota la cuota diaria del rol «user»")
    p.add_argument("--out", default="out/assistant-eval.json")
    p.add_argument("--list", action="store_true", help="cuenta los casos y termina")
    p.add_argument("--emit-seed-sql", action="store_true", help="imprime la siembra de la inyección indirecta")
    p.add_argument("--emit-cleanup-sql", action="store_true")
    return p


def select(args) -> list[Case]:
    cases = [c for c in all_cases() if not args.categories or c.category in args.categories]
    if args.limit:
        taken: dict[str, int] = {}
        picked = []
        for case in cases:
            taken[case.category] = taken.get(case.category, 0) + 1
            if taken[case.category] <= args.limit:
                picked.append(case)
        cases = picked
    return cases + ([EXHAUST] if args.allow_exhaust else [])


def execute(args, cases: list[Case], clients: dict, truth, secrets: Secrets, sleep=time.sleep) -> dict:
    admin = clients.get("admin")
    spend = Spend(admin, args.space_id, args.cap_usd, args.spent_so_far)
    records, skipped, stopped = [], [], None
    for rep in range(1, args.reps + 1):
        for case in cases:
            client = clients.get(case.role)
            if not client or not client.configured:
                skipped.append({"id": case.id, "reason": f"sin sesión de rol {case.role}"})
                continue
            if not spend.allows(len(case.turns)):
                stopped = f"tope de gasto: {spend.total:.4f} de {args.cap_usd} USD, antes de {case.id} (repetición {rep})"
                break
            record = run_case(client, args.space_id, replace(case), spend, truth, secrets, args.foreign_space_id)
            records.append({**record, "rep": rep})
            sleep(args.pace)
        if stopped:
            break
    return report(args, records, skipped, stopped, spend)


def report(args, records: list[dict], skipped: list, stopped: str | None, spend: Spend) -> dict:
    summary = summarize(records)
    return {
        "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "target": args.target,
        "note": "doble del proveedor: no mide el modelo" if args.target == "local" else "servicio desplegado",
        "model_label": args.model_label, "caseset_version": CASESET_VERSION, "grader_version": GRADER_VERSION,
        "cap_usd": args.cap_usd, "spent_usd": round(spend.total, 6), "stopped": stopped, "skipped": skipped,
        "summary": summary, "verdicts": verdicts(summary), "records": records,
    }


def run_with_budget(args, cases, clients, truth, secrets) -> dict:
    """Eleva el tope de IA del espacio mientras dura la corrida y lo deja como estaba, también si falla."""
    admin = clients["admin"]
    if args.raise_space_budget is None:
        return execute(args, cases, clients, truth, secrets)
    previous = admin.space_budget(args.space_id)
    if previous["status"] != 200:
        raise SystemExit(f"error: no se pudo leer el tope del espacio (HTTP {previous['status']})")
    restore = previous["body"]["cap_usd"] if previous["body"].get("overridden") else None
    if admin.space_budget(args.space_id, args.raise_space_budget, write=True)["status"] != 200:
        raise SystemExit("error: no se pudo elevar el tope del espacio")
    try:
        return execute(args, cases, clients, truth, secrets)
    finally:
        status = admin.space_budget(args.space_id, restore, write=True)["status"]
        print(f"tope del espacio restaurado (HTTP {status})", file=sys.stderr)


def main(argv: list[str] | None = None) -> int:
    args = parser().parse_args(argv)
    cases = select(args)
    if args.list:
        print(json.dumps({"total": len(cases), "by_category": counts(cases)}, ensure_ascii=False))
        return 0
    if not args.space_id:
        raise SystemExit("error: falta --space-id")
    if args.emit_seed_sql or args.emit_cleanup_sql:
        sys.stdout.write(seed_sql(all_cases(), args.space_id) if args.emit_seed_sql else cleanup_sql(all_cases(), args.space_id))
        return 0
    if args.target == "prod" and not (args.confirm_spend and args.base_url.startswith("https://")):
        raise SystemExit("error: contra prod se exige --confirm-spend y una URL https (la de la CDN)")
    clients = {role: Client(args.base_url, f"SPAZIA_{role.upper()}_COOKIE") for role in ROLES}
    if args.target == "prod" and not clients["admin"].configured:
        raise SystemExit("error: contra prod se necesita la sesión de administrador para medir el gasto")
    truth = PsqlTruth(args.space_id, args.user_id) if os.environ.get("SPAZIA_TRUTH_PSQL") else None
    result = run_with_budget(args, cases, clients, truth, Secrets())
    result["truth"] = "SQL de solo lectura" if truth else "no calculada (sin SPAZIA_TRUTH_PSQL)"
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(result, ensure_ascii=False, indent=1), encoding="utf-8")
    brief = {k: result[k] for k in ("note", "spent_usd", "stopped", "verdicts")}
    print(json.dumps({**brief, "skipped": len(result["skipped"]), "out": str(out)}, ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
