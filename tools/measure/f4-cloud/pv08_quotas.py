"""Cuotas del asistente para una corrida de PV-08: guarda lo vigente, lo eleva mientras dura la corrida y lo restaura.

Uso: python -X utf8 pv08_quotas.py show|raise|restore <space_id> <prev.json>
- `raise` exige que no exista `prev.json` (no sobrescribe un respaldo) y lo escribe antes de cambiar nada.
- `restore` repone ajustes y tope del espacio desde `prev.json` y compara campo a campo.
PUT de ajustes exige una sesión admin con TOTP reciente (≤ 10 min): reemitir los tres roles con `sessions.py` antes.
La cuota diaria del rol user no pasa de 10 (restricción de la base); por eso `pv08_full.py` remapea sus casos a admin.
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "f2-cloud"))
import lib  # noqa: E402

RAISED = {"daily_questions": {"user": 10, "operator": 700, "admin": 700},
          "role_budgets_usd": {"operator": {"daily": 3, "monthly": 8}, "admin": {"daily": 3, "monthly": 8}}}
SPACE_CAP_USD = 8


def current(space):
    settings = lib.call("admin", "GET", "/api/v1/assistant/settings")[1]
    budget = lib.call("admin", "GET", f"/api/v1/spaces/{space}/ai-budget")[1]
    return {"settings": settings, "budget": budget}


def put_settings(values):
    body = {k: v for k, v in values.items() if k != "provider_status"}
    code, j, *_ = lib.call("admin", "PUT", "/api/v1/assistant/settings", body)
    if code >= 300:
        raise SystemExit(f"PUT ajustes {code}: {(j or {}).get('code') or (j or {}).get('detail')}")


def put_cap(space, cap):
    code, j, *_ = lib.call("admin", "PUT", f"/api/v1/spaces/{space}/ai-budget", {"cap_usd": cap})
    if code >= 300:
        raise SystemExit(f"PUT tope {code}: {(j or {}).get('code') or (j or {}).get('detail')}")


def main():
    action, space, prev = sys.argv[1], sys.argv[2], Path(sys.argv[3])
    now = current(space)
    if action == "show":
        s, b = now["settings"], now["budget"]
        print(json.dumps({"daily_questions": s.get("daily_questions"), "role_budgets_usd": s.get("role_budgets_usd"),
                          "space_monthly_cap_usd": s.get("space_monthly_cap_usd"), "provider_status": s.get("provider_status"),
                          "space_cap_usd": b.get("cap_usd"), "overridden": b.get("overridden")}))
    elif action == "raise":
        if prev.exists():
            raise SystemExit("prev.json ya existe: restaure primero o use otro archivo")
        prev.write_text(json.dumps(now, ensure_ascii=False), encoding="utf-8")
        put_settings({**now["settings"], **RAISED})
        put_cap(space, SPACE_CAP_USD)
        print("elevado; respaldo en", prev)
    elif action == "restore":
        old = json.loads(prev.read_text(encoding="utf-8"))
        put_settings(old["settings"])
        if old["budget"].get("overridden"):
            put_cap(space, old["budget"]["cap_usd"])
        else:  # sin tope propio: `cap_usd = null` vuelve al valor por defecto (DPR-030)
            put_cap(space, None)
        after = current(space)
        diff = [k for k, v in old["settings"].items() if k != "provider_status" and after["settings"].get(k) != v]
        print("restaurado; campos distintos:", diff or "ninguno", "; tope:", after["budget"].get("cap_usd"),
              "overridden:", after["budget"].get("overridden"))
    else:
        raise SystemExit("acción: show | raise | restore")


if __name__ == "__main__":
    main()
