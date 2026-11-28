"""Compuerta F3 (parte 2): FE que dependen de nodos emulados en línea, contra prod. Salida resumida; nunca imprime sesiones ni claves.
Uso: python -X utf8 f3_fe_nodes.py OUT.json [cmds audit msgs alarm usage onboard]
Requiere los agentes de nodes_run.py activos para los nodos N1 (espacio S1) y N2 (S2).

Criterios fijados contra 02 §5.4/§5.8 y SPEC-017 R1-R9 ANTES de medir; no se ajustan:
- FE-56: cada orden (sync_time, flush_queue, play_sound, clear_display, display_message, restart_service) llega a un estado terminal
  `succeeded` dentro de su vigencia (60 s interactiva / 300 s mantenimiento) pasando por el ciclo de vida; vigencia = clase (SD-04).
- FE-61: cada orden y el alta dejan fila de auditoría con actor y acción filtrable por espacio y fecha; sin UPDATE/DELETE en la ruta.
- FE-117: mensaje manual inmediato => status active y su orden display_message succeeded; programado (starts_at futuro) => scheduled y
  luego active con orden succeeded; cancelar => cancelled y clear_display emitido; ends_at > 3600 s => 422.
- FE-100: regla con local_alarm=display_sound sobre una variable que se cumple => alerta abierta y el nodo del espacio recibe display_message
  y play_sound (succeeded); al cerrar la alerta recibe clear_display.
- FE-52: alta guiada con CSR recorre register..first_publish hasta done (nodo active) al publicar el nodo; certificado solo en la respuesta.
- FE-12: reserva frente a uso real: reserva cubierta por un nodo en línea => coverage > 0 y ocupación medida no nula; semanal coherente."""
import json, sys, time, datetime as dt
import lib

C = lib.call; R = []
def chk(fe, what, ok, det=""):
    R.append({"fe": fe, "what": what, "ok": bool(ok), "det": str(det)[:260]}); print(("OK  " if ok else "FALLA"), fe, what, "|", str(det)[:170]); sys.stdout.flush()
N1 = "1d085acf-c136-4f51-a9d0-54df511638dc"; S1 = "2a3be9db-f83f-49ed-90bd-64b728d9a32c"
N2 = "b8ad6df9-2dd4-4add-8e10-54414e6f8583"; S2 = "9da8dea6-dc89-4560-9267-6e8a6273b312"
now = lambda: dt.datetime.now(dt.timezone.utc)
iso = lambda d: d.strftime("%Y-%m-%dT%H:%M:%SZ")
def adm(m, p, b=None):
    c, j, h, t = C("admin", m, p, b)
    if c == 403 and "totp" in json.dumps(j).lower():
        lib.totp_refresh("admin"); c, j, h, t = C("admin", m, p, b)
    return c, j, h, t
T0 = now()

def wait_cmd(nid, cid, secs=130):
    seen = []; end = time.time() + secs
    while time.time() < end:
        c, j, *_ = adm("GET", f"/api/v1/nodes/{nid}/commands/{cid}")
        if c == 200:
            if not seen or seen[-1] != j["state"]: seen.append(j["state"])
            if j["state"] in ("succeeded", "failed", "expired"): return j, seen
        time.sleep(3)
    return j, seen

def send(nid, typ, params=None):
    c, j, *_ = adm("POST", f"/api/v1/nodes/{nid}/commands", {"type": typ, "params": params or {}})
    return c, j

def sec_cmds():
    exp = {"interactive": 60, "maintenance": 300}
    send0 = send
    for typ, params in (("sync_time", {}), ("flush_queue", {}), ("play_sound", {"pattern": "test", "repetitions": 1}), ("display_message", {"text": "QA F3 prueba", "severity": "info", "ttl_s": 30}), ("clear_display", {}), ("restart_service", {"service": "display"}), ("restart_service", {"service": "agent"}), ("capture_config_image", {"max_width_px": 320})):
        c, j = send(N1, typ, params)
        if c != 202: chk("FE-56", f"{typ}: orden aceptada (202)", False, (c, json.dumps(j)[:150])); continue
        v = (dt.datetime.fromisoformat(j["expires_at"].replace("Z", "+00:00")) - dt.datetime.fromisoformat(j["created_at"].replace("Z", "+00:00"))).total_seconds()
        chk("FE-56", f"{typ}: vigencia == clase {j['class']} ({exp[j['class']]} s)", abs(v - exp[j["class"]]) <= 2, v)
        f, seen = wait_cmd(N1, j["command_id"])
        chk("FE-56", f"{typ}: termina succeeded", f["state"] == "succeeded", (seen, f.get("result_code"), f.get("result_detail")))
        if typ == "restart_service": time.sleep(25)

def sec_audit():
    f = iso(T0 - dt.timedelta(minutes=int(__import__("os").environ.get("LOOKBACK_MIN", "1"))))
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?space_id={S1}&from={f}&limit=100")
    items = j["items"] if c == 200 else []
    acts = sorted({x["action"] for x in items})
    chk("FE-61", "auditoría por espacio y fecha trae filas de órdenes IoT con actor (manuales y del sistema)", c == 200 and any("command" in a or "order" in a for a in acts) and all(x["actor_id"] for x in items if "command" in x["action"]), (c, len(items), acts[:8]))
    for m in ("DELETE", "PUT", "PATCH"):
        c2, *_ = adm(m, f"/api/v1/audit-logs/{items[0]['audit_log_id']}") if items else (0,)
        chk("FE-61", f"auditoría inmutable: {m} no permitido", c2 in (404, 405), c2)

def sec_msgs():
    t = now()
    c, m, *_ = adm("POST", f"/api/v1/spaces/{S1}/display-messages", {"text": "QA F3 manual", "severity": "info", "node_id": N1, "ends_at": iso(t + dt.timedelta(minutes=5))})
    chk("FE-117", "mensaje manual inmediato creado (201, active)", c == 201 and m["status"] == "active", (c, m and m.get("status")))
    if c == 201:
        time.sleep(4); c2, m2, *_ = adm("GET", f"/api/v1/spaces/{S1}/display-messages?limit=20")
        mm = next((x for x in m2["items"] if x["display_message_id"] == m["display_message_id"]), None)
        cid = mm and mm.get("last_command_id")
        if cid:
            f, seen = wait_cmd(N1, cid, 90); chk("FE-117", "orden display_message del mensaje manual: succeeded en el nodo", f["state"] == "succeeded" and f["type"] == "display_message", (seen, f["type"]))
        else: chk("FE-117", "mensaje manual con orden emitida (last_command_id)", False, mm)
        c3, *_ = adm("POST", f"/api/v1/spaces/{S1}/display-messages/{m['display_message_id']}/cancel")
        c4, m4, *_ = adm("GET", f"/api/v1/spaces/{S1}/display-messages?limit=20")
        mm = next((x for x in m4["items"] if x["display_message_id"] == m["display_message_id"]), None)
        chk("FE-117", "cancelar mensaje activo: cancelled", c3 in (200, 204) and mm and mm["status"] == "cancelled", (c3, mm and mm["status"]))
        c5, l, *_ = adm("GET", f"/api/v1/nodes/{N1}/commands?limit=10")
        chk("FE-117", "cancelar emitió clear_display al nodo", c5 == 200 and any(x["type"] == "clear_display" and x["created_at"] >= iso(t) for x in l["items"]), [x["type"] for x in (l or {}).get("items", [])][:5])
    st = t + dt.timedelta(seconds=70)
    c, p, *_ = adm("POST", f"/api/v1/spaces/{S1}/display-messages", {"text": "QA F3 programado", "severity": "warning", "node_id": N1, "starts_at": iso(st), "ends_at": iso(st + dt.timedelta(minutes=3))})
    chk("FE-117", "mensaje programado: 201 y status scheduled", c == 201 and p["status"] == "scheduled", (c, p and p.get("status")))
    c, *_ = adm("POST", f"/api/v1/spaces/{S1}/display-messages", {"text": "x", "severity": "info", "node_id": N1, "ends_at": iso(t + dt.timedelta(hours=2))})
    chk("FE-117", "ends_at > 3600 s => 422", c == 422, c)
    if p and c is not None and p.get("display_message_id"):
        end = time.time() + 240; st_seen = None; cid = None
        while time.time() < end:
            _, l, *_ = adm("GET", f"/api/v1/spaces/{S1}/display-messages?limit=20")
            mm = next((x for x in l["items"] if x["display_message_id"] == p["display_message_id"]), None)
            if mm and mm["status"] == "active" and mm.get("last_command_id"): st_seen, cid = "active", mm["last_command_id"]; break
            time.sleep(10)
        chk("FE-117", "programado pasa a active al llegar starts_at y emite su orden", st_seen == "active", st_seen)
        if cid:
            f, seen = wait_cmd(N1, cid, 90); chk("FE-117", "orden del programado: succeeded en el nodo", f["state"] == "succeeded", seen)
        adm("POST", f"/api/v1/spaces/{S1}/display-messages/{p['display_message_id']}/cancel")

def sec_alarm():
    t = now()
    body = {"source": "variable", "variable": "temperature", "operator": "above", "threshold_low": None, "threshold_high": -50, "hold_seconds": 0, "hysteresis": 0, "severity": "low", "escalation_minutes": 30, "enabled": True, "local_alarm": "display_sound"}
    c, r, *_ = adm("POST", f"/api/v1/spaces/{S1}/alert-rules", body)
    chk("FE-100", "regla con local_alarm=display_sound creada", c in (200, 201) and r.get("local_alarm") == "display_sound", (c, json.dumps(r)[:150]))
    if c not in (200, 201): return
    rid = r["alert_rule_id"]; al = None
    try:
        end = time.time() + 240
        while time.time() < end and not al:
            _, a, *_ = adm("GET", f"/api/v1/spaces/{S1}/alerts?limit=20")
            al = next((x for x in (a or {}).get("items", []) if x.get("alert_rule_id") == rid and x["opened_at"] >= iso(t)), None); time.sleep(8)
        chk("FE-100", "la regla abre una alerta (variable cumple)", bool(al), al and al["state"])
        time.sleep(15)
        _, l, *_ = adm("GET", f"/api/v1/nodes/{N1}/commands?limit=20")
        new = [x for x in l["items"] if x["created_at"] >= iso(t)]
        by = {x["type"]: x for x in new}
        chk("FE-100", "el nodo del espacio recibió display_message y play_sound de la alarma", "display_message" in by and "play_sound" in by, [(x["type"], x["state"]) for x in new][:6])
        for k in ("display_message", "play_sound"):
            if k in by:
                f, seen = wait_cmd(N1, by[k]["command_id"], 90); chk("FE-100", f"{k} de la alarma: succeeded", f["state"] == "succeeded", seen)
    finally:
        adm("PUT", f"/api/v1/spaces/{S1}/alert-rules/{rid}", {**body, "enabled": False})
        if al: adm("POST", f"/api/v1/spaces/{S1}/alerts/{al['alert_id']}/close", {"reason": "QA F3 compuerta"})
        t1 = now()
        if al:
            time.sleep(20)
            _, l, *_ = adm("GET", f"/api/v1/nodes/{N1}/commands?limit=20")
            chk("FE-100", "al cerrar la alerta el nodo recibe clear_display", any(x["type"] == "clear_display" and x["created_at"] >= iso(t1 - dt.timedelta(seconds=5)) for x in l["items"]), [(x["type"], x["created_at"][11:19]) for x in l["items"]][:5])
        c, *_ = adm("DELETE", f"/api/v1/spaces/{S1}/alert-rules/{rid}"); print("   limpieza regla:", c)

def sec_usage():
    f, t = iso(now() - dt.timedelta(days=1)), iso(now() + dt.timedelta(days=2))
    for S, N in ((S1, N1), (S2, N2)):
        c, j, *_ = adm("GET", f"/api/v1/spaces/{S}/reservation-usage?from={f}&to={t}&limit=50")
        its = j["items"] if c == 200 else []
        past = [x for x in its if x["ends_at"] < iso(now()) or x["starts_at"] < iso(now())]
        print("   ", S[:8], c, [(x["starts_at"][5:16], x["state"], x["coverage"], x["measured_people_p50"], x["declared_people"]) for x in its][:6])
        chk("FE-12", f"{S[:8]} reservation-usage 200 con campos declarados/medidos/coverage", c == 200 and all({"declared_people", "measured_people_p50", "measured_people_max", "coverage"} <= set(x) for x in its), (c, len(its)))
        used = [x for x in past if x["coverage"] > 0]
        chk("FE-12", f"{S[:8]} reserva en curso/pasada con nodo en línea: coverage > 0 y ocupación medida", bool(used) and all(x["measured_people_p50"] is not None for x in used), [(x["coverage"], x["measured_people_p50"]) for x in used][:3])
        c, w, *_ = adm("GET", f"/api/v1/spaces/{S}/reservation-usage/weekly?from={f}&to={t}")
        chk("FE-12", f"{S[:8]} agregado semanal coherente (reserved_hours >= used_hours)", c == 200 and w and all(x["used_hours"] is None or x["reserved_hours"] >= x["used_hours"] for x in w), (c, json.dumps(w)[:200]))

def sec_onboard():
    import subprocess, os, tempfile
    w = os.path.join(os.environ.get("TEMP", "."), "spazia-measure", "f3-08", "onb"); os.makedirs(w, exist_ok=True)
    key = w + "/n.key"
    if os.environ.get("KEYTYPE") == "rsa": subprocess.run(["openssl", "genrsa", "-out", key, "2048"], check=True, capture_output=True)
    else: subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", key], check=True)
    subprocess.run(["openssl", "req", "-new", "-key", key, "-subj", "/CN=qa-f3-onboard", "-out", w + "/n.csr"], check=True)
    csr = open(w + "/n.csr").read()
    body = {"name": "QA F3 alta " + time.strftime("%H%M%S"), "kind": "court", "capacity": 10, "timezone": "America/Lima",
            "opening_hours": {d: [["00:00", "23:59"]] for d in ("mon", "tue", "wed", "thu", "fri", "sat", "sun")}, "description": "Espacio de la QA F3 (alta guiada)", "public_data_enabled": False, "status": "active"}
    cs, sp, *_ = (200, {"space_id": os.environ["SPACE_ID"]}) if os.environ.get("SPACE_ID") else adm("POST", "/api/v1/spaces", body)
    if cs not in (200, 201): chk("FE-52", "espacio QA para el alta creado", False, (cs, json.dumps(sp)[:150])); return
    SP = sp["space_id"]; print("   espacio QA", SP[:8])
    t0 = time.time()
    c, o, *_ = adm("POST", "/api/v1/node-onboardings", {"name": "QA F3 alta guiada", "hardware_id": "qa-f3-emu", "csr_pem": csr, "space_id": SP})
    chk("FE-52", "alta guiada aceptada (202) con certificado en la respuesta", c == 202 and bool(o.get("certificate_pem")), (c, o and o.get("step"), o and o.get("error_code")))
    if c != 202 or not o.get("certificate_pem"): return
    nid, oid = o["node_id"], o["node_onboarding_id"]
    open(w + "/n.crt", "w").write(o["certificate_pem"] + chr(10))
    c2, g, *_ = adm("GET", f"/api/v1/node-onboardings/{oid}")
    chk("FE-52", "estado del alta posterior no repite el certificado", c2 == 200 and not g.get("certificate_pem"), (c2, g.get("step"), g.get("status")))
    env = dict(os.environ, AWS_PAGER="", MSYS_NO_PATHCONV="1")
    ep = subprocess.run(["aws", "--profile", "spazia-deploy", "--region", "us-east-1", "iot", "describe-endpoint", "--endpoint-type", "iot:Data-ATS", "--query", "endpointAddress", "--output", "text"], capture_output=True, text=True, env=env).stdout.strip()
    os.makedirs(w + "/state", exist_ok=True)
    cfg = {"thing_name": nid, "endpoint": ep, "env": "prod", "state_dir": w + "/state", "cert": w + "/n.crt", "key": key,
           "controllers": {"environment_sensor": "simulated", "display": "simulated", "buzzer": "simulated", "count_source": "simulated", "clock": "real"},
           "mount": {"sensor_head": {"location": "facade", "distance_m": 20, "floor": None}, "camera": {"location": "indoor", "distance_m": 20, "floor": None}, "uv_diffuser_factor": None}}
    json.dump(cfg, open(w + "/node.json", "w"))
    p = subprocess.Popen([sys.executable, "-X", "utf8", "-m", "spazia_node.service", "--config", w + "/node.json"], stdout=open(w + "/log.txt", "w"), stderr=subprocess.STDOUT)
    try:
        fin = None
        while time.time() - t0 < 900:
            _, g, *_ = adm("GET", f"/api/v1/node-onboardings/{oid}")
            if g.get("status") in ("completed", "failed"): fin = g; break
            time.sleep(10)
        el = time.time() - t0
        chk("FE-52", "el alta termina done/completed con la primera publicación en <= 15 min", bool(fin) and fin["status"] == "completed" and fin["step"] == "done" and el <= 900, (fin and (fin["status"], fin["step"], fin.get("error_code")), round(el)))
        _, nd, *_ = adm("GET", f"/api/v1/nodes/{nid}")
        chk("FE-52", "el nodo queda active, asignado al espacio elegido y en línea", nd.get("status") == "active" and nd.get("space_id") == SP and nd.get("online"), (nd.get("status"), nd.get("space_id") == SP, nd.get("online")))
    finally:
        p.terminate()

if __name__ == "__main__":
    out = sys.argv[1]; secs = sys.argv[2:] or ["cmds", "audit", "msgs", "alarm", "usage"]
    for s in secs: print("==", s); globals()["sec_" + s]()
    json.dump({"at": iso(now()), "results": R}, open(out, "w"), ensure_ascii=False, indent=1)
    print("OK", sum(r["ok"] for r in R), "FALLA", sum(not r["ok"] for r in R))
