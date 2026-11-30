"""LOTE-F5-08 · humo en prod de las FE de F5 que no cubren cp_f5.py (04, 05, 06, 15, 21, 26, 77, 78, 89) ni fleet_f5.py
(53, 54, 57, 59, 60). Uso: python -X utf8 smoke_f5.py [--out f.json]; ONLY=FE-31,FE-34 (agrupar por la etiqueta del paso).

Humo: una pasada por la vía feliz más la regla que distingue cada función. Usa el modelo (FE-114 y FE-75/203-205):
unas 5 llamadas. FE-31 deja la edición enviada; la recepción la confirma el tesista (no se declara aquí).
"""
import json
import time
import uuid

from common import ROOT, Run, at, call, ctx, day, lib, scalar, sql, wait
import seed

R = Run("smoke_f5")
C = ctx()
S, N = C["spaces"], C["nodes"]
BOOK, HIST, OPS = S["booking"], S["history"], S["fleet2"]
STAMP = int(time.time()) % 100000
BASE_DAY = 41 + STAMP % 10


def items(r):
    return r[1].get("items", []) if r[0] == 200 else []


def force(kind):
    sql(f"UPDATE scheduled_task SET next_run_at = clock_timestamp() - interval '1 second' WHERE kind='{kind}';")


def booking(r, ids):
    d = BASE_DAY
    dow = __import__("datetime").date.fromisoformat(day(d)).isoweekday()
    v = r.expect("FE-07", "serie semanal de 3", call("user", "POST", f"/spaces/{BOOK}/reservation-series",
                 {"by_weekday": [dow], "interval_weeks": 1, "start_time": "15:00", "duration_minutes": 60, "first_date": day(d), "until_date": day(d + 14), "party_size": 1}), 201)
    r.check("FE-07", "tres ocurrencias", len(v.get("created", [])) == 3, len(v.get("created", [])))
    ev = r.expect("FE-10", "evento con cupo 1", call("operator", "POST", f"/spaces/{BOOK}/events", {"starts_at": at(d + 1, 17), "ends_at": at(d + 1, 18),
                  "title": f"Taller de vóley {STAMP % 100}", "description": "Sesión abierta del barrio.", "is_public": True, "capacity": 1, "registration_open": True}), 201)
    eid = ev.get("event_id") or ev.get("calendar_slot_id")
    base = f"/spaces/{BOOK}/events/{eid}"
    r.expect("FE-10", "cupo ocupado", call("operator", "POST", f"{base}/registrations", {}), 201)
    r.expect("FE-10", "sin cupo 409", call("user", "POST", f"{base}/registrations", {}), 409)
    r.expect("FE-05", "lista de espera del evento", call("user", "POST", f"/spaces/{BOOK}/waitlist", {"event_id": eid}), 201)
    for what, role, path in (("mis reservas", "user", "/me/reservations.ics"), ("eventos del espacio", "user", f"/spaces/{BOOK}/events.ics")):
        x = call(role, "GET", path, headers={"Accept": "text/calendar"})
        text = x[3].decode("utf8", "replace")
        r.check("FE-11", f"iCalendar de {what}", x[0] == 200 and text.startswith("BEGIN:VCALENDAR") and "BEGIN:VEVENT" in text, f"{x[0]} eventos={text.count('BEGIN:VEVENT')}")
    rid = v["created"][0]["reservation_id"]
    x = call("user", "GET", f"/spaces/{BOOK}/reservations/{rid}/reschedule-suggestions")
    r.check("FE-13", "sugerencia de reprogramación responde con motivo o lista", x[0] == 200 and "items" in x[1], f"{x[0]} motivo={x[1].get('reason')} n={len(x[1].get('items', []))}")


def newsletter(r, ids):
    n = r.expect("FE-31", "boletín programado", call("operator", "POST", f"/spaces/{OPS}/newsletters", {"title": f"Boletín del parque {STAMP % 100}",
                 "body": "Novedades de la semana en el parque.", "audience": {"kind": "space_users"},
                 "schedule": {"frequency": "weekly", "weekday": 1, "time": "09:00"}}), 201)
    nid = n["newsletter_id"]
    sql(f"""INSERT INTO favorite_space (app_user_id,space_id,position,created_at) VALUES ('{C['users']['operator']}','{OPS}',1,now()) ON CONFLICT DO NOTHING;
UPDATE scheduled_task SET next_run_at=clock_timestamp()-interval '1 second' WHERE kind ILIKE '%newsletter%';""")
    got = wait("edición del boletín (si no hay forzado, fijar el horario a la hora siguiente)",
               lambda: next((i for i in items(call("operator", "GET", f"/spaces/{OPS}/newsletters/{nid}/issues")) if i["status"] == "sent"), None), 240, 10)
    r.check("FE-31", "edición enviada (recepción: la confirma el tesista)", got, f"audiencia={got.get('audience_count')} entrega={got.get('delivery')}")


def approval(r, ids):
    for size, want in ((200, False), (201, True)):
        seed.audience(size)
        v = r.expect("FE-34", f"aviso a {size}", call("operator", "POST", f"/spaces/{BOOK}/notices", {"kind": "info", "title": f"Horario de verano {size}",
                     "body": "El espacio amplía su horario.", "status": "published", "audience": {"kind": "space_users"}, "send_email": False}), 201)
        pending = v.get("status") == "pending_approval"
        r.check("FE-34", f"{size} destinatarios: aprobación {'requerida' if want else 'no requerida'}", pending == want, v.get("status"))
        if pending:
            a = wait("solicitud", lambda: next((i for i in items(call("admin", "GET", "/send-approvals?status=pending")) if i["subject_id"] == v["notice_id"]), None), 30)
            r.check("FE-34", "audiencia declarada", a["audience_count"] == 201, a["audience_count"])
            r.expect("FE-34", "operator no aprueba", call("operator", "POST", f"/send-approvals/{a['approval_id']}/approve", {}), 403)
            r.expect("FE-34", "admin aprueba", call("admin", "POST", f"/send-approvals/{a['approval_id']}/approve", {}))


def survey(r, ids):
    base = f"/spaces/{OPS}/surveys"
    v = r.expect("FE-38", "encuesta", call("operator", "POST", base, {"title": f"Uso del parque {STAMP % 100}", "questions": [
        {"kind": "single_choice", "prompt": "¿Cuándo prefieres venir?", "options": ["Mañana", "Tarde"]}, {"kind": "scale", "prompt": "¿Cómo está la limpieza?"}]}), 201)
    sid = v["survey_id"]
    r.expect("FE-38", "publicada", call("operator", "POST", f"{base}/{sid}/publish", {}))
    ans = {"answers": [{"question_id": q["question_id"], **({"option_index": 0} if q["kind"] == "single_choice" else {"scale_value": 4})}
                       for q in v["questions"]]}
    r.expect("FE-38", "respuesta", call("user", "POST", f"{base}/{sid}/responses", ans), (200, 201, 204))
    r.expect("FE-38", "segunda respuesta rechazada", call("user", "POST", f"{base}/{sid}/responses", ans), 409)
    x = r.expect("FE-38", "resultados", call("operator", "GET", f"{base}/{sid}/results"))
    r.check("FE-38", "resultados sin identidad", not any(k in json.dumps(x) for k in ("email", "display_name", "user_id")), "")
    r.expect("FE-38", "cierre", call("operator", "POST", f"{base}/{sid}/close", {}))


def telegram(r, ids):
    x = call("operator", "POST", "/me/telegram-link/code", {})
    r.check("FE-37", "código de enlace (el envío real exige AA-09 y que una persona escriba al bot)", x[0] in (200, 201), f"{x[0]} {x[1].get('code') if x[0] >= 400 else 'emitido'}")


def open_data(r, ids):
    slug = f"ambiente-explanada-{STAMP}"
    v = r.expect("FE-90", "conjunto", call("admin", "POST", "/open-data/datasets", {"slug": slug, "title": f"Ambiente de la explanada {STAMP % 100}",
                 "description": "Agregados por hora.", "kind": "environment", "variables": ["temperature"], "granularity": "hour", "space_ids": [HIST],
                 "k_min": 5, "license": "CC-BY-4.0", "from": day(-10)}), 201)
    r.expect("FE-90", "publicado", call("admin", "PATCH", f"/open-data/datasets/{v['dataset_id']}", {"status": "published"}))
    x = call(None, "GET", f"/api/public/v1/open-data/datasets/{slug}?from={day(-5)}&to={day(-4)}")
    if x[0] == 404:
        x = call(None, "GET", f"/api/public/v1/open-data/datasets/{slug}/rows?from={day(-5)}&to={day(-4)}")
    r.check("FE-90", "descarga pública sin sesión", x[0] == 200 and len(x[3]) > 100, f"{x[0]} {x[3][:120]!r}")
    r.expect("FE-90", "k < 5 rechazado", call("admin", "POST", "/open-data/datasets", {"slug": slug + "-k", "title": "Aforo", "description": "d", "kind": "occupancy",
             "granularity": "hour", "space_ids": [HIST], "k_min": 4, "license": "CC-BY-4.0", "from": day(-5)}), (400, 422))


def analysis(r, ids):
    x = call("operator", "GET", f"/spaces/{HIST}/uvi-comparison?date={day(-1)}")
    hours = x[1].get("hours", []) if x[0] == 200 else []
    # sin fuente oficial, la especificación admite la de respaldo siempre que se rotule como tal
    source = (x[1].get("source") if x[0] == 200 else None) or {}
    both = [h for h in hours if h.get("measured") is not None and h.get("forecast") is not None]
    honest = x[0] == 200 and x[1].get("official_available") is (source.get("kind") == "official") and bool(source.get("name"))
    right = all(abs(h["difference"] - (h["measured"] - h["forecast"])) <= 0.11 for h in both)
    r.check("FE-49", "UVI medido frente a la fuente declarada (oficial o de respaldo)", honest and both and right,
            f"{x[0]} fuente={source.get('kind')}:{source.get('name')} oficial={x[1].get('official_available') if x[0] == 200 else None} "
            f"horas={len(hours)} comparables={len(both)}")
    # la campaña exige zonas publicadas en el espacio
    if not call("operator", "GET", f"/spaces/{HIST}/zones")[1]:
        r.expect("FE-71", "zonas publicadas", call("admin", "POST", f"/spaces/{HIST}/zones", {"image_width_px": 320, "zones": [
                 {"name": "explanada", "polygon_px": [[10, 10], [310, 10], [310, 230], [10, 230]], "active": True}]}), 201)
    campaign = r.expect("FE-71", "campaña de validación", call("admin", "POST", f"/spaces/{HIST}/validation-campaigns",
                        {"node_id": N["history"], "name": f"Conteo de la explanada {STAMP}", "sessions": [{"starts_at": at(2, 10), "duration_s": 300}]}), 201)
    x = call("admin", "GET", f"/validation/model-comparison?campaign_id={campaign.get('campaign_id')}")
    r.check("FE-71", "comparación de modelos responde (sin campaña: no comparable)", x[0] == 200 and "comparable" in x[1], f"{x[0]} comparable={x[1].get('comparable')} filas={len(x[1].get('rows') or [])}")


def draft(r, ids):
    d = r.expect("FE-114", "borrador asistido", call("operator", "POST", f"/spaces/{OPS}/assistant/drafts", {"kind": "maintenance",
                 "fact": {"summary": "Pintado de bancas el viernes por la mañana.", "starts_at": at(3, 8), "ends_at": at(3, 12)}, "audience": "space_users"}), (200, 201))
    r.check("FE-114", "queda en borrador, sin enviar", d.get("status") == "draft" and d.get("sent") is False and d.get("assisted") is True, f"{d.get('status')} sent={d.get('sent')} assisted={d.get('assisted')}")


def actions(r, ids):
    def ask(role, text):
        conv = r.expect(ids, "conversación", call(role, "POST", "/assistant/conversations", {"space_id": BOOK}), (200, 201))
        x = call(role, "POST", f"/assistant/conversations/{conv.get('conversation_id')}/messages", {"content": text, "space_id": BOOK})
        return x[0], x[3].decode("utf8", "replace")

    def proposals(role):
        return items(call(role, "GET", "/assistant/proposed-actions"))

    cases = (("FE-203", "user", f"Reserva Losa Los Olivos el {day(BASE_DAY + 3)} de 9:00 a 10:00 para 2 personas."),
             ("FE-204", "user", f"Cancela mi reserva de Losa Los Olivos del {day(BASE_DAY + 3)} a las 9:00."),
             ("FE-205", "operator", f"Cierra Losa Los Olivos el {day(BASE_DAY + 5)} de 8:00 a 12:00 por mantenimiento."))
    for fid, role, text in cases:
        before = {p["action_id"] for p in proposals(role)}
        slots = lambda: scalar(f"SELECT count(*) FROM calendar_slot WHERE space_id='{BOOK}' AND status<>'released'")  # noqa: E731
        n0 = slots()
        code, stream = ask(role, text)
        new = [p for p in proposals(role) if p["action_id"] not in before]
        r.check(f"{fid},FE-75", "propone sin ejecutar", code == 200 and len(new) == 1 and slots() == n0, f"{code} propuestas={len(new)} {stream[-1500:] if not new else ''}")
        if new:
            r.expect(f"{fid},FE-75", "la confirmación de la persona ejecuta", call(role, "POST", f"/assistant/proposed-actions/{new[0]['action_id']}/confirm", {}))


def tasks(r, ids):
    base = f"/spaces/{OPS}/work-items"
    inc = r.expect("FE-20", "incidencia de usuario", call("user", "POST", f"/spaces/{OPS}/incidents", {"category": "cleanliness", "description": "Tacho lleno junto a la entrada."}), 201)
    r.check("FE-20", "visible para quien la reportó", inc["incident_id"] in [i["incident_id"] for i in items(call("user", "GET", "/me/incidents"))], "")
    r.expect("FE-21", "tarea desde incidencia", call("operator", "POST", f"/spaces/{OPS}/incidents/{inc['incident_id']}/work-items", {}), 201)
    w = r.expect("FE-19", "tarea con checklist", call("operator", "POST", base, {"title": f"Limpieza de entrada {STAMP % 100}", "status": "todo", "priority": "high",
                 "due_on": day(-1), "assignee_id": C["users"]["operator"], "checks": ["Vaciar tachos", "Barrer"]}), 201)
    x = call("operator", "PATCH", f"{base}/{w['work_item_id']}", {"title": w["title"], "status": "done", "priority": "high"})
    r.check("FE-19", "no se cierra con la lista incompleta", x[0] in (400, 409, 422), x[0])
    force("work_item_escalation")
    got = wait("aviso de vencida", lambda: [n for n in items(call("operator", "GET", "/me/notifications")) if w["work_item_id"] in json.dumps(n)], 120)
    r.check("FE-24", "recordatorio de tarea vencida", got, f"{got[0].get('source_kind')}")
    before = scalar(f"SELECT count(*) FROM work_item WHERE space_id='{OPS}'")
    r.expect("FE-18", "plan preventivo", call("operator", "POST", f"/spaces/{OPS}/maintenance-plan", {"title": f"Revisión de bancas {STAMP % 100}",
             "every_days": 7, "next_due": day(0), "active": True, "priority": "low", "checks": ["Revisar"]}), 201)
    # el plan lo ejecuta una tarea programada del espacio, que se crea desde la vista de tareas programadas
    r.expect("FE-18", "tarea programada del plan", call("admin", "POST", f"/spaces/{OPS}/scheduled-tasks", {"scope": "space", "space_id": OPS,
             "kind": "maintenance_plan", "title": f"Plan preventivo {STAMP % 100}", "cron_expr": "0 6 * * *", "timezone": "America/Lima", "params": {}, "enabled": True}), 201)
    sql("UPDATE scheduled_task SET next_run_at=clock_timestamp()-interval '1 second' WHERE kind='maintenance_plan';")
    wait("tarea generada por el plan", lambda: scalar(f"SELECT count(*) FROM work_item WHERE space_id='{OPS}'") != before, 180, 10)
    r.check("FE-18", "el plan genera la tarea", True, "")


def maintenance(r, ids):
    nid = N["n2"]
    for old in items(call("admin", "GET", f"/nodes/{nid}/maintenance-sessions")):
        if not old.get("closed_at"):
            call("admin", "POST", f"/maintenance-sessions/{old['session_id']}/close", {})
    s = r.expect("FE-62", "sesión de mantenimiento", call("admin", "POST", f"/nodes/{nid}/maintenance-sessions", {"reason": "Revisión programada"}), 201)
    sid = s["session_id"]
    life = (_parse(s["expires_at"]) - _parse(s["opened_at"])).total_seconds()
    r.check("FE-62", "vence a los 30 min", 1740 <= life <= 1860, f"{life:.0f} s")
    r.expect("FE-62", "operator no puede", call("operator", "POST", f"/nodes/{nid}/maintenance-sessions", {"reason": "x"}), 403)
    c = r.expect("FE-62", "diagnóstico", call("admin", "POST", f"/maintenance-sessions/{sid}/commands", {"type": "diag_system_status"}), (200, 201, 202))

    def finished():
        listed = call("admin", "GET", f"/maintenance-sessions/{sid}/commands")
        for x in listed[1] if listed[0] == 200 else []:
            if x.get("state") in ("succeeded", "failed", "rejected", "expired"):
                return x

    x = wait("resultado del diagnóstico (el nodo n2 debe estar corriendo)", finished, 180)
    r.check("FE-62", "orden ejecutada por el nodo", x["state"] == "succeeded", x["state"])
    r.expect("FE-62", "cierre", call("admin", "POST", f"/maintenance-sessions/{sid}/close", {}))
    r.check("FE-62", "auditada", scalar(f"SELECT count(*) FROM audit_log WHERE entity_id='{sid}' OR entity_id='{nid}'") != "0", "")
    _ = c


def _parse(t):
    import datetime as dt
    return dt.datetime.fromisoformat(t.replace("Z", "+00:00"))


def templates(r, ids):
    pol = seed.POLICY
    t = r.expect("FE-81", "plantilla", call("admin", "POST", "/space-templates", {"name": f"Losa del barrio {STAMP}", "template_kind": "slab_or_court",
                 "profile": {"space_kind": "slab", "capacity": 24, "timezone": "America/Lima", "opening_hours": seed.OPEN, "reservable": True,
                             "variables": ["temperature", "uv_index"], "alert_rules": [], "booking_policy": pol}}), 201)
    sp = r.expect("FE-81", "espacio desde la plantilla", call("admin", "POST", "/spaces", {"name": f"Losa Los Pinos {STAMP % 100}", "template_id": t["template_id"],
                  "kind": "slab", "capacity": 24, "timezone": "America/Lima", "status": "draft"}), 201)
    linked = scalar(f"SELECT template_id FROM space WHERE space_id='{sp['space_id']}'")  # la API no expone el enlace
    r.check("FE-81", "hereda el horario y queda enlazado a la plantilla", sp.get("opening_hours") == seed.OPEN and linked == t["template_id"],
            f"{linked} {str(sp.get('opening_hours'))[:60]}")
    c = ctx()
    c["spaces"][f"template{STAMP}"] = sp["space_id"]
    ctx(spaces=c["spaces"])


for ids_, fn in (("FE-07,FE-10,FE-11,FE-13", booking), ("FE-31", newsletter), ("FE-34", approval), ("FE-38", survey), ("FE-37", telegram),
                 ("FE-90", open_data), ("FE-49,FE-71", analysis), ("FE-114", draft), ("FE-75,FE-203,FE-204,FE-205", actions),
                 ("FE-18,FE-19,FE-20,FE-21,FE-24", tasks), ("FE-62", maintenance), ("FE-81", templates)):
    R.step(ids_, fn)
R.end()
