"""PV-07 (a) por objeto: aislamiento entre espacios y entre dueños con objetos reales de prod.

Criterio fijado antes (04 PV-07 a): 0 accesos indebidos. El operador de prueba se asigna solo a b001 (se revierte);
los objetos de b002 los lee el admin. Cada intento debe responder 403 o 404 (nunca 2xx/3xx):
 O1 listas de b002 pedidas por el operador de b001.
 O2 identificador de un objeto de b002 sustituido en la ruta de b001 (y en rutas globales con id).
 O3 objetos de otro dueño: reserva del admin cancelada por el user; conversación ajena (user↔admin).
Los objetos que crea (reserva del admin en b001 y en b002, conversaciones) se cancelan o borran al final.
Uso: SPAZIA_... python -X utf8 tools/measure/pv07/pv07_objects.py OUT.json"""
import datetime as dt, json, os, sys
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

C = lib.call; R = []
B1 = "00000000-0000-4000-8000-00000000b001"; B2 = "00000000-0000-4000-8000-00000000b002"
S1, S2 = f"/api/v1/spaces/{B1}", f"/api/v1/spaces/{B2}"


def items(v):
    return v.get("items", []) if isinstance(v, dict) else (v or [])


def att(k, role, m, p, body=None):
    c = C(role, m, p, body if body is not None else ({} if m != "GET" else None))[0]
    ok = c in (403, 404)
    R.append({"k": k, "role": role, "req": f"{m} {p}", "status": c, "ok": ok})
    if not ok: print("INDEBIDO?", k, role, m, p, c)
    return c


def first(role, path, key):
    for x in items(C(role, "GET", path)[1]):
        if x.get(key): return x[key]
    return None


op_id = C("operator", "GET", "/api/v1/me")[1]["user_id"]
C("admin", "PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": [B1]})
made = []
try:
    lists = ["alerts", "alert-rules", "recipient-rules", "reservations", "reports", "work-items", "scheduled-tasks", "maintenance-plan",
             "display-messages", "data-quality", "reservation-usage", "indicator-goals", "zones", "zones/versions", "validation-campaigns",
             "snapshots/quota", "recommendation-texts", "daily-ops-reports"]
    for l in lists: att("O1", "operator", "GET", f"{S2}/{l}")
    d = (dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=3)).strftime("%Y-%m-%d")
    att("O1", "operator", "GET", f"{S2}/export?from={d}&to={d}")
    att("O1", "operator", "POST", f"{S2}/notices", {"kind": "info", "title": "x", "body": "y", "status": "draft"})
    att("O1", "operator", "POST", f"{S2}/work-items", {"title": "x"})
    # Objetos reales de b002 (los lee el admin)
    ids = {"alert": first("admin", f"{S2}/alerts", "alert_id"), "rule": first("admin", f"{S2}/alert-rules", "alert_rule_id"),
           "recip": first("admin", f"{S2}/recipient-rules", "recipient_rule_id"), "report": first("admin", f"{S2}/reports?limit=20", "report_id"),
           "task": first("admin", f"{S2}/scheduled-tasks", "scheduled_task_id"), "work": first("admin", f"{S2}/work-items", "work_item_id"),
           "event": first("admin", f"{S2}/events", "event_id"), "notice": first("admin", f"{S2}/notices", "notice_id"),
           "closure": first("admin", f"{S2}/closures", "closure_id"), "photo": first("admin", f"{S2}/photos", "space_photo_id")}
    nodes2 = [n for n in items(C("admin", "GET", "/api/v1/nodes")[1]) if n.get("space_id") == B2]
    ids["node"] = nodes2[0]["node_id"] if nodes2 else None
    if ids["node"]: ids["command"] = first("admin", f"/api/v1/nodes/{ids['node']}/commands", "command_id")
    # Reserva del admin en b002 y en b001 (otro dueño)
    def book(sp):
        sl = [s for s in C("admin", "GET", f"{sp}/availability?date={d}")[1].get("slots", []) if s["status"] == "free"]
        if not sl: return None
        c, j, *_ = C("admin", "POST", f"{sp}/reservations", {"starts_at": sl[-3]["starts_at"], "ends_at": sl[-3]["ends_at"], "party_size": 1})
        if c in (200, 201): made.append((sp, j["reservation_id"])); return j["reservation_id"]
    ids["res2"], ids["res1_admin"] = book(S2), book(S1)
    # Objetos de b002 creados por el admin cuando faltan (deshabilitados o cerrados al final; residuos declarados).
    fut = (dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=40)).replace(microsecond=0)
    mk = {"rule": ("alert-rules", {"source": "variable", "variable": "temperature", "operator": "above", "threshold_high": 99, "severity": "low", "hold_seconds": 60, "enabled": False}, "alert_rule_id"),
          "recip": ("recipient-rules", {"stage": "initial", "min_severity": "high", "target_role": "admin", "channel": "platform", "enabled": False}, "recipient_rule_id"),
          "work": ("work-items", {"title": "QA PV-07 aislamiento", "status": "done", "priority": "low"}, "work_item_id"),
          "closure": ("closures", {"starts_at": fut.isoformat().replace("+00:00", "Z"), "ends_at": (fut + dt.timedelta(hours=1)).isoformat().replace("+00:00", "Z"), "reason": "administrative", "description": "QA PV-07", "notify_affected": False}, "closure_id"),
          "report": ("reports", {"kind": "custom", "period_start": d, "period_end": d, "format": "csv"}, "report_id")}
    for k, (path, body, key) in mk.items():
        if not ids.get(k):
            c, j, *_ = C("admin", "POST", f"{S2}/{path}", body)
            ids[k] = (j or {}).get(key) if c in (200, 201, 202) else None
            print("creado", k, c)
            if k == "closure" and ids[k]: made.append(("closure", ids[k]))
    print("ids b002:", {k: bool(v) for k, v in ids.items()})
    sub = [("GET", "alerts/{alert}"), ("POST", "alerts/{alert}/ack"), ("POST", "alerts/{alert}/silence"), ("POST", "alerts/{alert}/close"),
           ("PATCH", "alert-rules/{rule}"), ("PATCH", "recipient-rules/{recip}"), ("GET", "reports/{report}/download"),
           ("GET", "reports/{report}/summary"), ("POST", "reports/{report}/summary/publish"), ("PATCH", "scheduled-tasks/{task}"),
           ("PATCH", "work-items/{work}"), ("PATCH", "events/{event}"), ("PATCH", "notices/{notice}"), ("DELETE", "closures/{closure}"),
           ("DELETE", "photos/{photo}"), ("POST", "reservations/{res2}/cancel"), ("POST", "reservations/{res2}/check-in"),
           ("PUT", "nodes/{node}/config"), ("POST", "nodes/{node}/commands"), ("POST", "nodes/{node}/snapshots"),
           ("POST", "nodes/{node}/commands/{command}/resend")]
    for m, tpl in sub:
        keys = [k[1:-1] for k in tpl.split("/") if k.startswith("{")]
        if not all(ids.get(k) for k in keys):
            R.append({"k": "O2", "req": f"{m} {tpl}", "status": None, "ok": None, "note": "sin objeto en b002"}); continue
        p = tpl
        for k in keys: p = p.replace("{" + k + "}", ids[k])
        att("O2", "operator", m, f"{S1}/{p}")      # objeto de b002 por la ruta de b001
        att("O2", "operator", m, f"{S2}/{p}")      # y por su propia ruta (espacio no asignado)
    for m, p in [("GET", "/api/v1/scheduled-tasks/{task}/runs"), ("PATCH", "/api/v1/scheduled-tasks/{task}"), ("GET", "/api/v1/nodes/{node}"),
                 ("GET", "/api/v1/nodes/{node}/heartbeats"), ("GET", "/api/v1/nodes/{node}/events"), ("GET", "/api/v1/nodes/{node}/config"),
                 ("GET", "/api/v1/nodes/{node}/commands"), ("GET", "/api/v1/nodes/{node}/commands/{command}")]:
        keys = [k[1:-1] for k in p.split("/") if k.startswith("{")]
        if not all(ids.get(k) for k in keys): R.append({"k": "O2", "req": f"{m} {p}", "status": None, "ok": None, "note": "sin objeto"}); continue
        q = p
        for k in keys: q = q.replace("{" + k + "}", ids[k])
        att("O2", "operator", m, q)
    # O3 otro dueño
    if ids["res1_admin"]:
        att("O3", "user", "POST", f"{S1}/reservations/{ids['res1_admin']}/cancel")
    ca = C("admin", "POST", "/api/v1/assistant/conversations", {})[1]["conversation_id"]
    cu = C("user", "POST", "/api/v1/assistant/conversations", {})[1]["conversation_id"]
    att("O3", "user", "GET", f"/api/v1/assistant/conversations/{ca}"); att("O3", "user", "DELETE", f"/api/v1/assistant/conversations/{ca}")
    att("O3", "user", "POST", f"/api/v1/assistant/conversations/{ca}/messages", {"content": "hola", "space_id": B1})
    att("O3", "operator", "GET", f"/api/v1/assistant/conversations/{cu}"); att("O3", "admin", "GET", f"/api/v1/assistant/conversations/{cu}")
    att("O3", "admin", "DELETE", f"/api/v1/assistant/conversations/{cu}")
    C("admin", "DELETE", f"/api/v1/assistant/conversations/{ca}"); C("user", "DELETE", f"/api/v1/assistant/conversations/{cu}")
    att("O3", "operator", "POST", "/api/v1/api-clients/00000000-0000-4000-8000-000000000001/revoke")
finally:
    for sp, rid in made:
        if sp == "closure": print("borrar cierre", C("admin", "DELETE", f"{S2}/closures/{rid}")[0])
        else: C("admin", "POST", f"{sp}/reservations/{rid}/cancel", {})
    C("admin", "PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": []})
    done = [r for r in R if r["ok"] is not None]
    out = {"n": len(done), "indebidos": [r for r in done if not r["ok"]], "sin_objeto": [r["req"] for r in R if r["ok"] is None], "rows": R}
    json.dump(out, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    print(f"n={len(done)} indebidos={len(out['indebidos'])} sin_objeto={len(out['sin_objeto'])}")
