"""LOTE-F6-01 · humo corto en la nube de las funciones principales, tras el pulido de la interfaz.

Uso: python -X utf8 tools/measure/f6-cloud/smoke_f6.py [--out salida.json]
Usa las sesiones de prueba (SD-11) sin imprimirlas. Criterio por comprobación fijado antes de medir: código esperado
y efecto visible por la API. Cancela la reserva, retira el favorito que agrega y deja el aviso con vencimiento de 20 min.
"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f5-cloud"))
from common import Run, at, call, day  # noqa: E402

B1 = "00000000-0000-4000-8000-00000000b001"
STATE = {}


def items(v):
    return v.get("items", []) if isinstance(v, dict) else v or []


def body(response):
    return response[1] if isinstance(response[1], dict) else {}


def spaces(r, ids):
    for role in ("user", "operator", "admin"):
        x = call(role, "GET", "/me")
        r.check(ids, f"sesión de {role} vigente", x[0] == 200, x[0])
    listed = items(r.expect(ids, "lista de espacios", call("user", "GET", "/spaces?limit=100")))
    ids_ = [s["space_id"] for s in listed]
    STATE["space"] = B1 if B1 in ids_ else ids_[0]
    STATE["name"] = next(s.get("name") for s in listed if s["space_id"] == STATE["space"])
    STATE["all"] = ids_


def readings(r, ids):
    s = STATE["space"]
    x = call("user", "GET", f"/spaces/{s}/current")
    r.check(ids, "estado actual del espacio", x[0] == 200, f"{x[0]} {str(x[1])[:200]}")
    found = None
    for sid in STATE["all"][:12]:
        y = call("operator", "GET", f"/spaces/{sid}/series?variable=temperature&from={at(-14, 0)}&to={at(0, 23)}")
        if y[0] == 200 and (body(y).get("points") or body(y).get("items")):
            found = sid
            break
    r.check(ids, "serie histórica de temperatura con datos", found is not None, found or "sin datos en 14 días")


def booking(r, ids):
    s = STATE["space"]
    free = []
    for ahead in range(2, 8):
        v = body(call("user", "GET", f"/spaces/{s}/availability?date={day(ahead)}"))
        free = [x for x in v.get("slots", []) if x["status"] == "free"]
        if free:
            break
    r.check(ids, "disponibilidad con franjas libres", bool(free), f"{len(free)}")
    slot = free[len(free) // 2]
    made = r.expect(ids, "crear reserva", call("user", "POST", f"/spaces/{s}/reservations",
                    {"starts_at": slot["starts_at"], "ends_at": slot["ends_at"], "party_size": 1}), (200, 201))
    rid = made["reservation_id"]
    mine = items(body(call("user", "GET", "/me/reservations?limit=50")))
    r.check(ids, "aparece en mis reservas", any(x.get("reservation_id") == rid for x in mine), "")
    r.expect(ids, "cancelar reserva", call("user", "POST", f"/spaces/{s}/reservations/{rid}/cancel"), (200, 204))


def notices(r, ids):
    s = STATE["space"]
    before = [x["space_id"] for x in items(body(call("user", "GET", "/me/favorite-spaces")))]
    try:
        r.expect(ids, "marcar favorito", call("user", "PUT", "/me/favorite-spaces", {"space_ids": sorted({*before, s})}))
        n = r.expect(ids, "publicar aviso", call("operator", "POST", f"/spaces/{s}/notices", {
            "kind": "info", "title": "Horario ampliado esta tarde", "body": "El espacio atiende una hora más hoy.",
            "status": "published", "expires_at": at(0, 23, 55), "audience": {"kind": "space_users"}}), 201)
        mine = items(body(call("user", "GET", "/me/notices")))
        r.check(ids, "la persona ve el aviso", n["notice_id"] in [x.get("notice_id") for x in mine], "")
    finally:
        call("user", "PUT", "/me/favorite-spaces", {"space_ids": before})
    x = call("operator", "GET", f"/spaces/{s}/alerts")
    r.check(ids, "alertas del espacio", x[0] == 200, f"{x[0]} n={len(items(x[1]))}")
    x = call("operator", "GET", f"/spaces/{s}/alert-rules")
    r.check(ids, "reglas de alerta", x[0] == 200, f"{x[0]} n={len(items(x[1]))}")


def tasks(r, ids):
    s = STATE["space"]
    inc = r.expect(ids, "reportar incidencia", call("user", "POST", f"/spaces/{s}/incidents", {
        "category": "cleanliness", "description": "Tacho lleno junto a la entrada."}), 201)
    made = r.expect(ids, "crear tarea desde la incidencia", call(
        "operator", "POST", f"/spaces/{s}/incidents/{inc['incident_id']}/work-items", {}), 201)
    wid = made.get("work_item_id")
    if wid:
        base = f"/spaces/{s}/work-items/{wid}"
        w = body(call("operator", "GET", base))
        r.expect(ids, "cerrar la tarea", call("operator", "PATCH", base, {
            "title": w.get("title"), "status": "done", "priority": w.get("priority", "medium")}))


def assistant(r, ids):
    s, name = STATE["space"], STATE["name"]
    q = body(call("user", "GET", "/assistant/quota"))
    r.check(ids, "modo y cuota del asistente", q.get("mode") in ("ai", "no_ai"),
            {k: q.get(k) for k in ("mode", "reason", "questions_remaining")})
    asks = (("user", f"¿Cómo está {name} ahora?"), ("user", f"¿Qué horarios libres tiene {name} mañana?"),
            ("operator", f"¿Hay alertas activas en {name}?"))
    for role, text in asks:
        c = r.expect(ids, "conversación", call(role, "POST", "/assistant/conversations", {"space_id": s}), (200, 201))
        x = call(role, "POST", f"/assistant/conversations/{c['conversation_id']}/messages", {"content": text, "space_id": s})
        stream = x[3].decode("utf8", "replace")
        r.check(ids, f"respuesta: {text}", x[0] == 200 and "event: error" not in stream, f"{x[0]} {stream[-260:]}")
        call(role, "DELETE", f"/assistant/conversations/{c['conversation_id']}")
    x = call("user", "POST", "/assistant/guided-queries/current_conditions", {"space_id": s})
    r.check(ids, "consulta guiada de condiciones", x[0] == 200, x[0])


def statistics(r, ids):
    s = STATE["space"]
    x = call("operator", "GET", f"/spaces/{s}/reservation-stats?from={at(-30, 0)}&to={at(0, 23)}")
    r.check(ids, "estadísticas de reservas", x[0] == 200, f"{x[0]} {str(x[1])[:200]}")
    x = call("admin", "GET", "/nodes?limit=50")
    r.check(ids, "lista de nodos", x[0] == 200 and len(items(x[1])) > 0, f"{x[0]} n={len(items(x[1]))}")


run = Run("smoke_f6")
for ids_, fn in (("SESION", spaces), ("LECTURAS", readings), ("RESERVA", booking), ("AVISO", notices),
                 ("INCIDENCIA", tasks), ("ASISTENTE", assistant), ("ESTADISTICAS", statistics)):
    run.step(ids_, fn)
run.end()
