"""LOTE-F5-08 · CP-34, CP-25, CP-26, CP-39, CP-41 y CP-42 contra prod. Uso: python -X utf8 cp_f5.py [--out f.json]; ONLY=CP-34,CP-26.

CP-34/25/26/41/42 no interfieren entre sí. CP-39 va al final de la ventana: ONLY=CP-39 (corta el nodo víctima).
Criterios fijados antes de medir (04 §4; SPEC-025 a 030). n = 3 repeticiones donde el caso es de aceptación repetible.
"""
import os
import subprocess
import sys
import time

from common import F5_DIR, LIMA, ROOT, Run, at, call, ctx, day, dt, iso, scalar, sql, wait

R = Run("cp_f5")
C = ctx()
S = C["spaces"]
N = C["nodes"]
BOOK, HIST = S["booking"], S["history"]


def force(kind):
    sql(f"UPDATE scheduled_task SET next_run_at = clock_timestamp() - interval '1 second' WHERE kind='{kind}';")


def mine(kind):
    return [n for n in call("user", "GET", "/me/notifications")[1].get("items", []) if n.get("source_kind") == kind]


def reserve(role, days, hour, size=1):
    return call(role, "POST", f"/spaces/{BOOK}/reservations", {"starts_at": at(days, hour), "ends_at": at(days, hour + 1), "party_size": size})


def cp34(r, ids):
    base = 40 + int(time.time()) % 16  # franjas nuevas en cada corrida, dentro de la anticipación máxima
    for i in range(3):
        d = base + i
        # Recordatorio: se programa al reservar y sale una sola vez.
        v = r.expect(ids, f"rep {i + 1}: reserva", reserve("user", d, 8), 201)
        rid = v["reservation_id"]
        wait("recordatorio programado", lambda: scalar(f"SELECT count(*) FROM reservation_reminder WHERE reservation_id='{rid}' AND state='scheduled'") != "0", 60)
        sql(f"UPDATE reservation_reminder SET due_at=now()-interval '1 second' WHERE reservation_id='{rid}' AND state='scheduled';")
        wait("aviso de recordatorio", lambda: [n for n in mine("reminder") if n.get("source_id") == rid], 90)
        time.sleep(9)
        got = len([n for n in mine("reminder") if n.get("source_id") == rid])
        r.check(ids, f"rep {i + 1}: un solo recordatorio", got == 1, f"avisos={got}")
        # Libera el cupo diario de la persona antes de la lista de espera.
        r.expect(ids, f"rep {i + 1}: cancela la reserva del recordatorio", call("user", "POST", f"/spaces/{BOOK}/reservations/{rid}/cancel"))
        # Lista de espera: franja llena, cancelación, oferta, aceptación.
        held = r.expect(ids, f"rep {i + 1}: franja llena por otra persona", reserve("operator", d, 10, 20), 201)
        q = r.expect(ids, f"rep {i + 1}: ingreso a la lista", call("user", "POST", f"/spaces/{BOOK}/waitlist", {"starts_at": at(d, 10), "ends_at": at(d, 11)}), 201)
        t0 = time.time()
        r.expect(ids, f"rep {i + 1}: cancelación", call("operator", "POST", f"/spaces/{BOOK}/reservations/{held['reservation_id']}/cancel"))
        wid = q["waitlist_entry_id"]

        def entry():
            force("waitlist_offers")
            body = call("user", "GET", "/me/waitlist")[1]
            return next((x for x in body.get("items", []) if x["waitlist_entry_id"] == wid and x["status"] == "offered"), None)

        e = wait("oferta", entry, 120, 6)
        r.check(ids, f"rep {i + 1}: oferta con vencimiento", bool(e.get("offer_expires_at")), f"s_hasta_oferta={time.time() - t0:.0f}")
        r.expect(ids, f"rep {i + 1}: aceptación crea la reserva", call("user", "POST", f"/spaces/{BOOK}/waitlist/{wid}/accept"))
    # Liberación sin sanción por falta de registro de llegada.
    pol = call("operator", "GET", f"/spaces/{BOOK}/booking-policy")[1]
    r.expect(ids, "política con registro de llegada", call("operator", "PUT", f"/spaces/{BOOK}/booking-policy", {**pol, "check_in_required": True}))
    try:
        rid = r.expect(ids, "reserva sin llegada", reserve("user", base + 5, 8), 201)["reservation_id"]
        start = "date_trunc('minute', now()) - interval '20 minutes'"
        sql(f"""UPDATE calendar_slot SET slot=tstzrange({start}, {start}+interval '60 minutes')
 WHERE calendar_slot_id=(SELECT calendar_slot_id FROM reservation WHERE reservation_id='{rid}');
UPDATE reservation SET starts_at={start}, ends_at={start}+interval '60 minutes', created_at={start}-interval '1 day' WHERE reservation_id='{rid}';""")
        force("no_show_release")
        wait("liberación", lambda: scalar(f"SELECT status FROM reservation WHERE reservation_id='{rid}'") == "released", 120)
        reason = scalar(f"SELECT release_reason FROM reservation WHERE reservation_id='{rid}'")
        text = " ".join(f"{n.get('title')} {n.get('body')}" for n in mine("reservation_released"))
        bad = [w for w in ("penaliz", "penalidad", "sanci", "incumpl", "multa", "castig") if w in text.lower()]
        r.check(ids, "liberada por no_show, avisada y sin sanción", reason == "no_show" and text and not bad, f"motivo={reason} vetadas={bad}")
    finally:
        call("operator", "PUT", f"/spaces/{BOOK}/booking-policy", pol)


def cp25(r, ids):
    force("anomaly_scan")
    exp = {"uv_index": "hour_of_week_deviation", "relative_humidity": "impossible_value", "temperature": "abrupt_jump"}
    frm = to = day(-1)  # el contrato pide días locales, ambos incluidos

    def items(var):
        return call("operator", "GET", f"/spaces/{HIST}/anomalies?variable={var}&from={frm}&to={to}")[1].get("items", [])

    wait("barrido de anomalías", lambda: items("uv_index"), 180, 10)
    for var, kind in exp.items():
        got = items(var)
        kinds = sorted({x.get("kind") or x.get("rule") or x.get("type") for x in got}, key=str)
        r.check(ids, f"anomalía sembrada en {var}: {kind} y ninguna otra regla", kinds == [kind] and len(got) == 1, f"n={len(got)} reglas={kinds}")
    code, f, _, _ = call("operator", "GET", f"/spaces/{HIST}/forecast?date={day(1)}")
    r.check(ids, "pronóstico rotulado como referencial", code == 200 and f.get("label") == "Referencial, no confiable" and f.get("available"),
            f"{code} etiqueta={f.get('label')} disponible={f.get('available')} puntos={len(f.get('points') or [])}")
    code, f, _, _ = call("operator", "GET", f"/spaces/{S['victim']}/forecast?date={day(1)}")
    r.check(ids, "sin 4 semanas no hay curva (FE-77)", code == 200 and f.get("available") is False and not f.get("points"),
            f"{code} disponible={f.get('available')} motivo={f.get('reason')} días={f.get('days_with_data')}")


def open_alert(space):
    """Regla de temperatura baja en un espacio con nodo publicando: la alerta nace por la vía normal."""
    call("operator", "POST", f"/spaces/{space}/alert-rules", {"source": "variable", "variable": "temperature", "operator": "above",
         "threshold_high": 5, "hold_seconds": 0, "hysteresis": 0.5, "severity": "medium", "enabled": True, "escalation_minutes": 60})

    def first():
        return next(iter(call("operator", "GET", f"/spaces/{space}/alerts").__getitem__(1).get("items", [])), None)

    return wait("alerta abierta (¿está publicando el nodo n1? fleet_f5.py run)", first, 240, 10)


def close_tasks(space, alert_id):
    """Una alerta admite una sola tarea abierta: cierra las que dejó una corrida anterior."""
    for w in call("operator", "GET", f"/spaces/{space}/work-items?limit=100")[1]:
        if w.get("alert_id") != alert_id or w.get("status") == "done":
            continue
        path = f"/spaces/{space}/work-items/{w['work_item_id']}"
        checks = call("operator", "GET", f"{path}/checks")[1]
        for c in (checks.get("items", []) if isinstance(checks, dict) else checks):
            call("operator", "PATCH", f"{path}/checks/{c['check_id']}", {"done": True})
        cur = call("operator", "GET", path)[1]
        body = {k: cur.get(k) for k in ("title", "description", "priority", "assignee_id", "alert_id", "due_on", "incident_id", "asset_id") if cur.get(k) is not None}
        call("operator", "PATCH", path, {**body, "status": "done"})


def cp26(r, ids):
    space = S["fleet1"]
    alert = open_alert(space)
    close_tasks(space, alert["alert_id"])
    for i in range(3):
        item = r.expect(ids, f"rep {i + 1}: tarea desde la alerta",
                        call("operator", "POST", f"/spaces/{space}/alerts/{alert['alert_id']}/work-items", {}), 201) if i == 0 else \
            r.expect(ids, f"rep {i + 1}: tarea manual enlazada a la alerta", call("operator", "POST", f"/spaces/{space}/work-items",
                     {"title": f"Revisar sombra del sector {i}", "status": "todo", "priority": "medium", "alert_id": alert["alert_id"],
                      "checks": ["Inspeccionar el sector"]}), 201)
        wid = item["work_item_id"]
        path = f"/spaces/{space}/work-items/{wid}"
        for state in ("in_progress", "done"):
            cur = call("operator", "GET", path)[1]
            if state == "done":
                checks = call("operator", "GET", f"{path}/checks")[1]
                for c in (checks.get("items", []) if isinstance(checks, dict) else checks):
                    call("operator", "PATCH", f"{path}/checks/{c['check_id']}", {"done": True})
                cur = call("operator", "GET", path)[1]
            body = {k: cur.get(k) for k in ("title", "description", "priority", "assignee_id", "alert_id", "due_on", "incident_id", "asset_id") if cur.get(k) is not None}
            r.expect(ids, f"rep {i + 1}: mover a {state}", call("operator", "PATCH", path, {**body, "status": state}))
        a = call("operator", "GET", f"/spaces/{space}/alerts/{alert['alert_id']}/work-items")[1]
        linked = [str(x) for x in (a.get("items", []) if isinstance(a, dict) else a)]
        r.check(ids, f"rep {i + 1}: la alerta muestra la tarea", any(wid in x for x in linked), f"enlazadas={len(linked)}")
    r.check(ids, "usuario sin acceso al tablero", call("user", "GET", f"/spaces/{space}/work-items")[0] in (403, 404)
            or "items" not in call("user", "GET", f"/spaces/{space}/work-items")[1], "")


def cp41(r, ids):
    r.expect(ids, "interruptor encendido", call("admin", "PUT", "/feature-switches/sensorthings_facade", {"enabled": True}))
    key = r.expect(ids, "cliente de API", call("admin", "POST", "/api-clients", {"name": f"Consulta académica {int(time.time()) % 10000}",
                   "scopes": ["space:read", "aggregates:read"], "quota_per_minute": 60, "space_ids": [HIST]}), 201)["api_key"]
    h = {"X-API-Key": key}
    things = call(None, "GET", "/sensorthings/v1.1/Things", headers=h)
    r.check(ids, "Things incluye el espacio", things[0] == 200 and HIST in [t.get("@iot.id") for t in things[1].get("value", [])], things[0])
    for i, d in enumerate((-2, -3, -4)):
        frm, to = at(d, 6), at(d, 19)  # `to` de la API propia es excluyente; `le` de la fachada incluye la hora 18
        own = call(None, "GET", f"/api/public/v1/spaces/{HIST}/series?variable=temperature&step=hour&from={frm}&to={to}", headers=h)
        obs = call(None, "GET", f"/sensorthings/v1.1/Datastreams('{HIST}~temperature')/Observations?$count=true&$filter=phenomenonTime%20ge%20{frm}%20and%20phenomenonTime%20le%20{at(d, 18)}", headers=h)
        a = own[1].get("points", []) if own[0] == 200 else []
        b = obs[1].get("value", []) if obs[0] == 200 else []
        same = len(a) > 0 and len(a) == len(b)
        r.check(ids, f"rep {i + 1}: fachada y API propia devuelven las mismas observaciones", same, f"{own[0]}/{obs[0]} propias={len(a)} fachada={len(b)}")
    post = call(None, "POST", "/sensorthings/v1.1/Things", {}, headers=h)
    r.check(ids, "escritura 405 con Allow GET (FE-89)", post[0] == 405 and "GET" in str({k.lower(): v for k, v in post[2].items()}.get("allow")), post[0])
    r.expect(ids, "interruptor apagado", call("admin", "PUT", "/feature-switches/sensorthings_facade", {"enabled": False}))
    off = wait("404 con el interruptor apagado", lambda: call(None, "GET", "/sensorthings/v1.1/Things", headers=h)[0] == 404, 90)
    r.check(ids, "apagado responde 404", off, "")


def cp42(r, ids):
    space = S["fleet2"]
    for i in range(3):
        name = f"Luminaria {int(time.time()) % 100000}-{i}"
        body = {"name": name, "kind": "lighting", "serial": f"LUM-{int(time.time())}-{i}", "installed_on": day(-30), "location_note": "Acceso norte"}
        a = r.expect(ids, f"rep {i + 1}: alta de activo", call("operator", "POST", f"/spaces/{space}/assets", body), 201)
        r.expect(ids, f"rep {i + 1}: duplicado 409", call("operator", "POST", f"/spaces/{space}/assets", body), 409)
        r.expect(ids, f"rep {i + 1}: tarea enlazada al activo", call("operator", "POST", f"/spaces/{space}/work-items",
                 {"title": f"Cambiar {name}", "status": "todo", "priority": "low", "asset_id": a.get("asset_id")}), 201)
        listed = call("operator", "GET", f"/spaces/{space}/assets")[1].get("items", [])
        r.check(ids, f"rep {i + 1}: aparece en el inventario", a.get("asset_id") in [x.get("asset_id") for x in listed], f"n={len(listed)}")
    code, j, _, _ = call("user", "GET", f"/spaces/{space}/assets")
    r.check(ids, "usuario sin acceso al inventario", code == 403 or "items" not in j, code)


def cp39(r, ids):
    nid = N["victim"]
    out = F5_DIR / "cp39"
    env = {**os.environ, "SPAZIA_NODE_CERT_DIR": str(F5_DIR / "certs"), "SPAZIA_IOT_ENVIRONMENT": "prod",
           "SPAZIA_IOT_ENDPOINT": __import__("json").loads((F5_DIR / "nodes" / "n1" / "node.json").read_text())["endpoint"]}
    start = iso()
    p = subprocess.run([sys.executable, "-X", "utf8", str(ROOT / "tools/measure/measurelib/fleet_runner.py"), "--sink", "iot", "--env", "prod",
                        "--node-ids", nid, "--minutes", "3", "--inject-repeat", "3000", "--inject-at", "30", "--inject-rate", "100",
                        "--no-align", "--out", str(out)], env=env, capture_output=True, text=True, timeout=420)
    sent = (out / "inject.json").read_text() if (out / "inject.json").exists() else (p.stderr or p.stdout)[-200:]
    r.check(ids, "ráfaga publicada", (out / "inject.json").exists(), sent)
    state = wait("estado de cuarentena", lambda: call("admin", "GET", f"/nodes/{nid}")[1].get("quarantine_state"), 180, 10)
    r.check(ids, "el núcleo corta el nodo", state == "cut", f"estado={state}")
    audit = scalar(f"SELECT count(*) FROM audit_log WHERE entity_id='{nid}' AND action='node.cut' AND ts >= '{start}'")
    r.check(ids, "una fila de auditoría del corte", audit == "1", f"filas={audit}")

    def alarm():
        q = subprocess.run(["aws", "cloudwatch", "describe-alarm-history", "--alarm-name", "tesis-spazia-prod-node-quarantine",
                            "--history-item-type", "StateUpdate", "--start-date", start, "--query",
                            "length(AlarmHistoryItems[?contains(HistorySummary,'to ALARM')])", "--output", "text",
                            "--profile", "spazia-deploy", "--region", "us-east-1"], capture_output=True, text=True)
        return q.stdout.strip() not in ("", "0", "None")

    r.check(ids, "alarma de cuarentena en ALARM", wait("alarma", alarm, 600, 20), "tesis-spazia-prod-node-quarantine")


for ids_, fn in (("CP-34", cp34), ("CP-25", cp25), ("CP-26", cp26), ("CP-42", cp42), ("CP-41", cp41), ("CP-39", cp39)):
    if ids_ == "CP-39" and "CP-39" not in R.only:
        print("(CP-39 se corre aparte, al final: ONLY=CP-39)")
        continue
    R.step(ids_, fn)
R.end()
