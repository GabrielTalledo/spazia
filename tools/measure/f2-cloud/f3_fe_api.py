"""Compuerta F3: comprobaciones mínimas por API contra prod (sesiones SD-11; nunca imprime sesiones). Salida resumida.
Uso: python -X utf8 f3_fe_api.py OUT.json [seccion ...]   (secciones: stats quality patterns goals audit consent notif reco report tasks recipient closure)

Criterios fijados contra los maestros (02 §FE, 04 CP) ANTES de medir; no se ajustan para que pasen:
- FE-46: cada indicador del catálogo trae definición visible (nombre, fuente, operación); la comparación entre espacios devuelve un
  valor por espacio solicitado y sus días son idénticos a /indicators de cada espacio; el rol user ve el subconjunto permitido.
- FE-47: ventanas 6h, 24h y 7d aceptadas; completitud en [0,1]; la completitud de 6h coincide (±0,02) con los minutos con dato de la serie
  por minuto del mismo intervalo [from,to) entre los 360; hay edad (p50/p95) y latencia por salto en la respuesta; ventana inválida => 400.
- FE-76: los 4 tipos de patrón responden; `sufficient` == (days_with_data >= min_days); el perfil horario coincide con la media de la serie por hora
  agrupada por hora local; con pocos días se indica el mínimo (min_days).
- FE-86: la luz del semáforo cambia al cruzar la meta (verde/ámbar/rojo) según dirección y umbrales con el mismo valor.
- FE-91: filtros de auditoría por actor, acción, espacio y fecha devuelven solo filas que cumplen; sin DELETE/PUT/PATCH en la ruta.
- FE-30: preferencia de canal y consentimiento se registran con fecha, con historial; correo sin consentimiento => 422.
- FE-36: bandeja con lectura individual (read_at) y masiva (read-all) y enlace al origen (source_kind/source_id).
- FE-109: editar un texto con variable se versiona (updated_at avanza) y se aplica a /recommendations sin desplegar.
- FE-73: reporte bajo demanda PDF y xlsx con secciones elegibles: llegan a ready y el archivo tiene la firma del formato.
- FE-118: tarea programada de fecha fija (report y notice) se ejecuta y deja historial de ejecuciones con estado.
- FE-108: regla de destinatarios se crea, lista, edita (horario de silencio) y valida entradas inválidas.
- FE-32/FE-111: un cierre con notify_affected avisa al afectado; las estadísticas de reservas igualan al registro de reservas."""
import json, sys, time, io, zipfile, datetime as dt, uuid, urllib.request
import lib

C = lib.call; R = []
def chk(fe, what, ok, det=""):
    R.append({"fe": fe, "what": what, "ok": bool(ok), "det": str(det)[:260]}); print(("OK  " if ok else "FALLA"), fe, what, "|", str(det)[:170]); sys.stdout.flush()
B1 = "00000000-0000-4000-8000-00000000b001"; B2 = "00000000-0000-4000-8000-00000000b002"; B3 = "00000000-0000-4000-8000-00000000b003"
S1 = "2a3be9db-f83f-49ed-90bd-64b728d9a32c"; S2 = "9da8dea6-dc89-4560-9267-6e8a6273b312"
Z = dt.timezone(dt.timedelta(hours=-5))
now = dt.datetime.now(dt.timezone.utc)
iso = lambda d: d.strftime("%Y-%m-%dT%H:%M:%SZ")
def adm(method, path, body=None):
    c, j, h, t = C("admin", method, path, body)
    if c == 403 and isinstance(j, dict) and "totp" in json.dumps(j).lower():
        lib.totp_refresh("admin"); c, j, h, t = C("admin", method, path, body)
    return c, j, h, t
op_id = C("operator", "GET", "/api/v1/me")[1]["user_id"]
def assign(ids): return adm("PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": ids})[0]
tag = "QA F3 " + now.strftime("%m%d%H%M")

def sec_stats():
    c, j, *_ = C("admin", "GET", "/api/v1/indicator-definitions")
    want = [f"IND-{i:02d}" for i in list(range(1, 27)) + [30]]  # IND-27..29 son de F4 (plan/destinos.csv)
    chk("FE-46", "catálogo (admin): los 27 indicadores de F3 (IND-01..26 y 30), cada uno con nombre, fuente y operación visibles", c == 200 and [x["indicator_code"] for x in j] == want and all(x.get("name") and x.get("source") and x.get("operation") for x in j), (c, len(j or [])))
    cu, ju, *_ = C("user", "GET", "/api/v1/indicator-definitions")
    chk("FE-46", "catálogo (user): subconjunto no vacío, contenido en el del admin", cu == 200 and 0 < len(ju) <= len(j) and {x["indicator_code"] for x in ju} <= set(want), (cu, len(ju or [])))
    f, t = "2026-11-20T05:00:00Z", "2026-11-28T05:00:00Z"
    sp = f"{B1},{B2},{B3}"
    c, j, *_ = C("admin", "GET", f"/api/v1/indicator-comparison?indicator_code=IND-01&space_ids={sp}&from={f}&to={t}")
    ok = c == 200 and [x["space_id"] for x in j["spaces"]] == sp.split(",")
    chk("FE-46", "comparación IND-01 entre 3 espacios: un registro por espacio pedido", ok, (c, [x["space_name"] for x in (j or {}).get("spaces", [])]))
    if c == 200:
        for x in j["spaces"]:
            c2, j2, *_ = C("admin", "GET", f"/api/v1/spaces/{x['space_id']}/indicators?indicator_code=IND-01&from={f}&to={t}")
            chk("FE-46", f"comparación == indicadores del espacio {x['space_name']} (días y valores)", c2 == 200 and [(d["day"], d["value"]) for d in x["days"]] == [(d["day"], d["value"]) for d in j2], (c2, len(j2 or [])))
    c, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/indicators?indicator_code=IND-01&from={f}&to={t}"); chk("FE-46", "user ve indicadores del subconjunto (200)", c == 200, c)
    c, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/data-quality"); chk("FE-46", "user no ve calidad de datos (403)", c == 403, c)

def series_min(S, a, b):
    pts = []; d = a
    while d < b:
        e = min(d + dt.timedelta(hours=8), b)
        c, j, *_ = C("admin", "GET", f"/api/v1/spaces/{S}/series?variable=temperature&granularity=minute&from={iso(d)}&to={iso(e)}")
        pts += [p for p in (j or {}).get("points", []) if p.get("mean") is not None] if c == 200 else []
        d = e
    return pts

def sec_quality():
    for S in (B1, S1):
        for w, mins in (("6h", 360), ("24h", 1440), ("7d", 10080)):
            c, j, *_ = C("admin", "GET", f"/api/v1/spaces/{S}/data-quality?window={w}")
            if c != 200 or not j: chk("FE-47", f"{S[-4:]} ventana {w} responde 200", False, c); continue
            for n in j:
                ok = 0 <= n["completeness"] <= 1 and n["window"] == w and set(n["hop_latency_p95_ms"]) >= {"edge", "ingest", "store"} and "age_p50_s" in n and "gap_count" in n
                chk("FE-47", f"{S[-4:]} {w}: completitud en [0,1], edad, huecos y latencia por salto presentes", ok, f"compl={round(n['completeness'], 4)} gaps={n['gap_count']} p50={n['age_p50_s']}")
            if w == "6h":
                n = j[0]; a = dt.datetime.fromisoformat(n["from"].replace("Z", "+00:00")); b = dt.datetime.fromisoformat(n["to"].replace("Z", "+00:00"))
                have = {p["ts"][:16] for p in series_min(S, a, b)}
                ref = len(have) / 360
                chk("FE-47", f"{S[-4:]} 6h: completitud == minutos con dato de la serie / 360 (±0,02)", abs(n["completeness"] - ref) <= 0.02, f"api={round(n['completeness'], 4)} ref={round(ref, 4)} min={len(have)}")
    c, *_ = C("admin", "GET", f"/api/v1/spaces/{B1}/data-quality?window=3h"); chk("FE-47", "ventana inválida => 400", c == 400, c)
    nid = C("admin", "GET", f"/api/v1/spaces/{B1}/data-quality?window=24h")[1][0]["node_id"]
    c, j, *_ = C("admin", "GET", f"/api/v1/nodes/{nid}/data-quality?window=24h"); chk("FE-47", "calidad por nodo (200, mismo nodo)", c == 200 and j["node_id"] == nid, c)

def sec_patterns():
    assign([B1])
    try:
        f, t = "2026-11-20T05:00:00Z", "2026-11-28T05:00:00Z"
        for role in ("operator", "admin"):
            for k in ("hourly_profile", "day_hour", "weekday", "week"):
                c, j, *_ = C(role, "GET", f"/api/v1/spaces/{B1}/patterns?kind={k}&variable=temperature&from={f}&to={t}&granularity=hour")
                chk("FE-76", f"{role} patrón {k}: 200, sufficient == (days_with_data >= min_days)", c == 200 and j["sufficient"] == (j["days_with_data"] >= j["min_days"]), (c, j and (j["days_with_data"], j["min_days"], len(j["cells"]))))
        c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{B1}/patterns?kind=hourly_profile&variable=temperature&from={f}&to={t}&granularity=hour")
        if c == 200:
            print("   celda ejemplo:", json.dumps(j["cells"][:2]))
        # referencia: perfil horario de un espacio con datos de hoy == media de la serie por hora (hora local de Lima)
        w0, w1 = "2026-11-27T00:00:00Z", "2026-11-28T12:00:00Z"
        c, j, *_ = C("admin", "GET", f"/api/v1/spaces/{S1}/patterns?kind=hourly_profile&variable=temperature&from={w0}&to={w1}&granularity=hour")
        c2, k, *_ = C("admin", "GET", f"/api/v1/spaces/{S1}/series?variable=temperature&granularity=hour&from={w0}&to={w1}")
        ref = {}
        for p in (k or {}).get("points", []):
            if p.get("mean") is not None: ref.setdefault((int(p["ts"][11:13]) - 5) % 24, []).append(p["mean"])
        got = {x["hour"]: x for x in (j or {}).get("cells", []) if x["n"]}
        okp = c == 200 and c2 == 200 and set(got) == set(ref) and len(ref) >= 2 and all(abs(got[h]["p50"] - sum(v) / len(v)) <= 1e-3 for h, v in ref.items() if len(v) == 1)
        chk("FE-76", "perfil horario (espacio QA con datos): horas con dato y mediana == serie por hora en hora local (n puntos = 1 por hora)", okp, (sorted(got), sorted(ref)))
        c, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/patterns?kind=hourly_profile&variable=temperature&from={f}&to={t}&granularity=hour"); chk("FE-76", "user ve el perfil horario (U: perfil)", c == 200, c)
        c, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/patterns?kind=day_hour&variable=temperature&from={f}&to={t}&granularity=hour"); chk("FE-76", "user no ve el mapa día x hora (403)", c == 403, c)
        c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{B1}/patterns?kind=hourly_profile&variable=temperature&from=2026-11-01T05:00:00Z&to=2026-11-02T05:00:00Z&granularity=hour")
        chk("FE-76", "periodo sin datos: indica el mínimo de días y sufficient=false", c == 200 and j["sufficient"] is False and j["min_days"] >= 1, (c, j and (j["days_with_data"], j["min_days"])))
    finally:
        assign([])

def sec_goals():
    f, t = "2026-11-20T05:00:00Z", "2026-11-28T05:00:00Z"
    c, j0, *_ = C("admin", "GET", f"/api/v1/spaces/{B1}/indicator-goals"); had = j0
    P = f"/api/v1/spaces/{B1}/indicator-goals/IND-01"
    try:
        seen = {}
        for nm, body in (("rojo", {"direction": "lower_is_better", "warn_value": 3, "alert_value": 5}), ("ámbar", {"direction": "lower_is_better", "warn_value": 5, "alert_value": 20}), ("verde", {"direction": "lower_is_better", "warn_value": 20, "alert_value": 30}),
                         ("rojo-hib", {"direction": "higher_is_better", "warn_value": 30, "alert_value": 20}), ("verde-hib", {"direction": "higher_is_better", "warn_value": 3, "alert_value": 1})):
            c, j, *_ = adm("PUT", P, body); seen[nm] = (c, j and j.get("light"), j and j.get("value"))
        print("   semáforo:", seen)
        want = {"rojo": "red", "ámbar": "amber", "verde": "green", "rojo-hib": "red", "verde-hib": "green"}
        chk("FE-86", "el semáforo cambia al cruzar la meta (valor IND-01 fijo; 5 combinaciones dirección/umbral)", all(seen[k][0] == 200 and seen[k][1] == v for k, v in want.items()), seen)
        c, j, *_ = adm("PUT", P, {"direction": "lower_is_better", "warn_value": 9, "alert_value": 3}); chk("FE-86", "umbrales incoherentes (aviso > alerta con menor es mejor) => 400/422", c in (400, 422), c)
        c, *_ = C("user", "PUT", P, {"direction": "lower_is_better", "warn_value": 3, "alert_value": 5}); chk("FE-86", "user no fija metas (403)", c == 403, c)
    finally:
        c, *_ = adm("DELETE", P); chk("FE-86", "limpieza: meta eliminada (204/200)", c in (200, 204), c)

def sec_audit():
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?limit=200"); items = (j or {}).get("items", [])
    chk("FE-91", "consulta de auditoría (admin) devuelve filas", c == 200 and len(items) > 0, (c, len(items)))
    act = next((x["action"] for x in items if x.get("space_id")), items[0]["action"] if items else "x")
    sp = next((x["space_id"] for x in items if x.get("space_id")), None)
    actor = next((x["actor_id"] for x in items if x.get("actor_id")), None)
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?action={act}&limit=100"); r = (j or {}).get("items", []); chk("FE-91", f"filtro por acción {act}: todas las filas la cumplen", c == 200 and r and all(x["action"] == act for x in r), len(r))
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?space_id={sp}&limit=100"); r = (j or {}).get("items", []); chk("FE-91", "filtro por espacio: todas del espacio", c == 200 and r and all(x["space_id"] == sp for x in r), len(r))
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?actor_id={actor}&limit=100"); r = (j or {}).get("items", []); chk("FE-91", "filtro por actor: todas del actor", c == 200 and r and all(x["actor_id"] == actor for x in r), len(r))
    d0 = (now - dt.timedelta(hours=1)).strftime("%Y-%m-%dT%H:%M:%SZ")
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?from={d0}&limit=200"); r = (j or {}).get("items", [])
    ts = [x.get("ts") for x in r]
    chk("FE-91", "filtro por fecha (from = hace 1 h): todas las filas >= from y hay filas", c == 200 and r and all(x and x >= d0 for x in ts), (c, len(r), ts[-1:]))
    c, j, *_ = adm("GET", f"/api/v1/audit-logs?to=2020-01-01T00:00:00Z&limit=10"); chk("FE-91", "filtro por fecha en el pasado remoto: 0 filas", c == 200 and (j or {}).get("items") == [], c)
    a0 = items[0]["audit_log_id"]
    for m in ("PUT", "PATCH", "DELETE"):
        c, *_ = adm(m, f"/api/v1/audit-logs/{a0}", {} if m != "DELETE" else None); chk("FE-91", f"{m} sobre una fila de auditoría no existe (404/405; registro inalterable)", c in (404, 405), c)
    c, *_ = C("operator", "GET", "/api/v1/audit-logs?limit=5"); chk("FE-91", "operador no consulta la auditoría (403)", c == 403, c)

def sec_consent():
    c, j0, *_ = C("operator", "GET", "/api/v1/me/notification-settings"); chk("FE-30", "ajustes iniciales del operador (200)", c == 200, j0)
    c, j, *_ = C("operator", "PUT", "/api/v1/me/notification-settings", {"preferred_channel": "email"}); chk("FE-30", "correo como canal sin consentimiento => 422", c == 422, (c, (j or {}).get("detail")))
    try:
        c, j, *_ = C("operator", "PUT", "/api/v1/me/notification-settings", {"consent": {"channel": "email", "granted": True, "notice_version": "2026-11"}})
        cs = (j or {}).get("consents", [])
        chk("FE-30", "consentimiento registrado con fecha y versión del aviso", c == 200 and cs and cs[0]["granted"] is True and cs[0]["decided_at"] and cs[0]["notice_version"], (c, cs))
        c, j, *_ = C("operator", "PUT", "/api/v1/me/notification-settings", {"preferred_channel": "email"}); chk("FE-30", "con consentimiento, canal preferido email (200)", c == 200 and j["preferred_channel"] == "email", (c, j and j["preferred_channel"]))
        c, j, *_ = C("operator", "GET", "/api/v1/me/notification-settings"); chk("FE-30", "persiste al releer", c == 200 and j["preferred_channel"] == "email", j)
    finally:
        C("operator", "PUT", "/api/v1/me/notification-settings", {"preferred_channel": "platform"})
        c, j, *_ = C("operator", "PUT", "/api/v1/me/notification-settings", {"consent": {"channel": "email", "granted": False, "notice_version": "2026-11"}})
        chk("FE-30", "retiro del consentimiento (200) y vuelve a plataforma", c == 200 and j["preferred_channel"] == "platform", (c, j))
    c, j, *_ = C("operator", "GET", "/api/v1/me/notification-consents"); it = (j or {}).get("items", [])
    chk("FE-30", "historial: la concesión y el retiro quedan con fecha, del más reciente al más antiguo", c == 200 and len(it) >= 2 and it[0]["granted"] is False and it[1]["granted"] is True and it[0]["decided_at"] >= it[1]["decided_at"], [(x["granted"], x["decided_at"]) for x in it[:3]])

def sec_notif():
    c, j, *_ = C("admin", "GET", "/api/v1/me/notifications?limit=50"); items = (j or {}).get("items", [])
    chk("FE-36", "bandeja del admin con avisos (200)", c == 200 and len(items) > 0, (c, len(items)))
    chk("FE-36", "cada aviso trae origen (source_kind) y para reporte/aviso/cierre su source_id (enlace al origen)", all(x.get("source_kind") for x in items) and all(x.get("source_id") for x in items if x["source_kind"] in ("report", "notice", "closure", "reservation")), sorted({x["source_kind"] for x in items}))
    un = [x for x in items if x["read_at"] is None]
    if un:
        n = un[0]["notification_id"]; c, *_ = C("admin", "POST", f"/api/v1/me/notifications/{n}/read"); chk("FE-36", "lectura individual (200/204)", c in (200, 204), c)
        c, j, *_ = C("admin", "GET", "/api/v1/me/notifications?limit=50"); chk("FE-36", "el aviso queda con read_at y los demás sin tocar", next(x for x in j["items"] if x["notification_id"] == n)["read_at"] and sum(1 for x in j["items"] if x["read_at"] is None) == len(un) - 1, len(un))
    else: chk("FE-36", "hay un aviso sin leer para probar lectura individual", False, "ninguno")
    c, *_ = C("admin", "POST", "/api/v1/me/notifications/read-all"); chk("FE-36", "lectura masiva (200/204)", c in (200, 204), c)
    c, j, *_ = C("admin", "GET", "/api/v1/me/notifications?unread=true&limit=50"); chk("FE-36", "tras leer todo no quedan sin leer", c == 200 and j["items"] == [], (c, len((j or {}).get("items", []))))
    c, j, *_ = C("user", "GET", "/api/v1/me/notifications?limit=5"); chk("FE-36", "user tiene su propia bandeja (200) sin avisos ajenos", c == 200, c)

def sec_reco():
    P = f"/api/v1/spaces/{B1}/recommendation-texts"
    c, j, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/recommendations"); codes = [(x["code"], x.get("variables")) for x in (j or [])]; print("   recomendaciones vigentes:", codes[:6])
    c, j, *_ = adm("GET", P); cur = (j or {}).get("items", [])
    code = next((x["code"] for x in (C("user", "GET", f"/api/v1/spaces/{B1}/recommendations")[1] or [])), None)
    if not code: chk("FE-109", "hay una recomendación vigente para editar", False, "ninguna"); return
    txt1 = f"{tag}: IUV {{iuv}} y temperatura {{temperatura}}"
    try:
        c, j, *_ = adm("PUT", P, {"items": [{"recommendation_code": code, "text": txt1}]}); u1 = (j or {}).get("items", [{}])[0].get("updated_at")
        chk("FE-109", "editar el texto con variables {iuv} y {temperatura} (200, con updated_at)", c == 200 and u1, (c, code))
        time.sleep(1.2)
        c, j, *_ = adm("PUT", P, {"items": [{"recommendation_code": code, "text": txt1 + " v2"}]}); u2 = (j or {}).get("items", [{}])[0].get("updated_at")
        chk("FE-109", "segundo cambio versiona (updated_at avanza)", c == 200 and u2 and u2 > u1, (u1, u2))
        c, j, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/recommendations"); m = next((x["message"] for x in (j or []) if x["code"] == code), "")
        chk("FE-109", "se aplica sin desplegar: /recommendations muestra el texto nuevo con las variables resueltas (sin llaves)", tag in m and "{" not in m, m[:120])
        c, *_ = C("user", "PUT", P, {"items": [{"recommendation_code": code, "text": "x"}]}); chk("FE-109", "user no edita textos (403)", c == 403, c)
        c, *_ = adm("PUT", P, {"items": [{"recommendation_code": code, "text": "x" * 281}]}); chk("FE-109", "texto de 281 caracteres => 400/422", c in (400, 422), c)
    finally:
        # restaurar: sin DELETE en el contrato; se prueba volver al texto original
        orig = next((x["text"] for x in cur if x["recommendation_code"] == code), None)
        if orig: c, *_ = adm("PUT", P, {"items": [{"recommendation_code": code, "text": orig}]}); chk("FE-109", "limpieza: texto original repuesto", c == 200, c)
        else:
            c, j, *_ = adm("GET", P); print("   [sin texto original que reponer: la edición de QA queda como versión vigente]")

def wait_report(S, rid, role="admin"):
    st = None
    for _ in range(40):
        c, j, *_ = C(role, "GET", f"/api/v1/spaces/{S}/reports?limit=20"); st = next((x for x in (j or {}).get("items", []) if x["report_id"] == rid), {}).get("status")
        if st in ("ready", "failed"): break
        time.sleep(3)
    return st
def dl(S, rid, role="admin"):
    c, j, *_ = C(role, "GET", f"/api/v1/spaces/{S}/reports/{rid}/download"); u = (j or {}).get("url")
    if c != 200 or not u: return c, b""
    return c, urllib.request.urlopen(u if u.startswith("http") else lib.BASE + u, timeout=60).read()

def sec_report():
    for fmt, sig in (("pdf", b"%PDF"), ("xlsx", b"PK")):
        c, j, *_ = adm("POST", f"/api/v1/spaces/{B1}/reports", {"kind": "custom", "period_start": "2026-11-26", "period_end": "2026-11-27", "format": fmt, "sections": ["summary", "environment"]})
        rid = (j or {}).get("report_id"); chk("FE-73", f"solicitud de reporte {fmt} con 2 secciones (202)", c == 202 and rid, (c, (j or {}).get("detail")))
        if rid:
            st = wait_report(B1, rid); chk("FE-73", f"reporte {fmt} llega a ready", st == "ready", st)
            if st == "ready":
                c, body = dl(B1, rid); chk("FE-73", f"descarga {fmt}: firma del formato {sig!r} y tamaño > 1 KB", c == 200 and body[:len(sig)] == sig and len(body) > 1000, (c, len(body)))
                if fmt == "xlsx":
                    z = zipfile.ZipFile(io.BytesIO(body)); chk("FE-73", "xlsx: libro con >= 1 hoja (secciones elegidas)", len([n for n in z.namelist() if n.startswith("xl/worksheets/sheet")]) >= 1, [n for n in z.namelist() if "sheet" in n][:4])
    c, *_ = adm("POST", f"/api/v1/spaces/{B1}/reports", {"kind": "custom", "period_start": "2026-11-26", "period_end": "2026-11-27", "format": "doc"}); chk("FE-73", "formato inválido => 400", c == 400, c)

def sec_tasks():
    fut = now + dt.timedelta(seconds=90)
    ids = {}
    assign([S1])
    try:
        specs = {"report": {"params": {"period": "weekly", "format": "pdf", "sections": ["summary"]}},
                 "notice": {"params": {"kind": "info", "title": tag, "body": "Aviso programado de QA"}}}
        for kind, extra in specs.items():
            body = {"scope": "space", "space_id": S1, "kind": kind, "run_at": iso(fut), "title": f"{tag} {kind}", "timezone": "America/Lima", "enabled": True, **extra}
            c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{S1}/scheduled-tasks", body); tid = (j or {}).get("scheduled_task_id")
            chk("FE-118", f"operador crea tarea {kind} de fecha fija en +90 s (201)", c == 201 and tid, (c, (j or {}).get("detail") or (j or {}).get("errors")))
            if tid: ids[kind] = tid
        if ids:
            time.sleep(max(0, (fut - dt.datetime.now(dt.timezone.utc)).total_seconds()) + 75)
            for kind, tid in ids.items():
                c, j, *_ = C("operator", "GET", f"/api/v1/scheduled-tasks/{tid}/runs"); runs = (j or {}).get("items", j if isinstance(j, list) else [])
                chk("FE-118", f"tarea {kind}: historial de ejecuciones con estado succeeded y número de intento", c == 200 and any(r["status"] == "succeeded" and r["attempt"] >= 1 for r in runs), [(r["status"], r["attempt"], r.get("error")) for r in runs][:3])
                c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{S1}/scheduled-tasks"); its = (j or {}).get("items", j or [])
                t = next((x for x in its if x["scheduled_task_id"] == tid), {})
                chk("FE-118", f"tarea {kind}: last_run_at fijado tras ejecutar", bool(t.get("last_run_at")), t.get("last_run_at"))
        c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{S1}/scheduled-tasks", {"scope": "space", "space_id": S1, "kind": "purge", "run_at": iso(fut), "title": tag, "timezone": "America/Lima", "params": {}, "enabled": True}); chk("FE-118", "operador no crea tareas de limpieza (403)", c == 403, c)
        c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{S1}/scheduled-tasks", {"scope": "space", "space_id": S1, "kind": "report", "run_at": iso(fut), "cron_expr": "0 8 * * 1", "title": tag, "timezone": "America/Lima", "params": {"period": "weekly", "format": "pdf", "sections": ["summary"]}, "enabled": True}); chk("FE-118", "cron_expr y run_at a la vez => 400/422 (exactamente uno)", c in (400, 422), c)
    finally:
        for kind, tid in ids.items():
            C("operator", "PATCH", f"/api/v1/spaces/{S1}/scheduled-tasks/{tid}", {"scope": "space", "space_id": S1, "kind": kind, "run_at": iso(now + dt.timedelta(days=60)), "title": f"{tag} {kind}", "timezone": "America/Lima", "params": specs[kind]["params"], "enabled": False})
        assign([])

def sec_recipient():
    P = f"/api/v1/spaces/{S2}/recipient-rules"; rid = None
    try:
        b = {"stage": "initial", "min_severity": "medium", "target_role": "operator", "channel": "platform", "quiet_start": "22:00", "quiet_end": "06:00", "enabled": True}
        c, j, *_ = adm("POST", P, b); rid = (j or {}).get("recipient_rule_id"); chk("FE-108", "crea regla (rol, severidad mínima, canal, silencio 22:00-06:00) 201", c == 201 and rid, (c, (j or {}).get("detail")))
        c, j, *_ = adm("GET", P); r = next((x for x in (j if isinstance(j, list) else (j or {}).get("items", [])) if x.get("recipient_rule_id") == rid), None)
        chk("FE-108", "la regla se lista con sus campos (listado 200)", c == 200 and r and r["min_severity"] == "medium" and r["quiet_start"] == "22:00" and r["target_role"] == "operator", r)
        c, j, *_ = adm("PATCH", f"{P}/{rid}", dict(b, min_severity="high", channel="email", quiet_start="23:00", quiet_end="05:30")); chk("FE-108", "edita (PATCH) severidad, canal y horario de silencio (200; el contrato no tiene quiet_enabled)", c == 200 and j["min_severity"] == "high" and j["channel"] == "email" and j["quiet_start"] == "23:00" and j["quiet_end"] == "05:30", (c, j))
        c, *_ = adm("POST", P, dict(b, min_severity="critical")); chk("FE-108", "severidad inválida => 400", c == 400, c)
        c, *_ = adm("POST", P, dict(b, quiet_start="25:99")); chk("FE-108", "hora de silencio inválida => 400", c == 400, c)
        c, *_ = C("user", "POST", P, b); chk("FE-108", "user no crea reglas (403)", c == 403, c)
    finally:
        if rid: c, j, *_ = adm("PATCH", f"{P}/{rid}", dict(b, enabled=False)); chk("FE-108", "limpieza: regla desactivada (el contrato no tiene DELETE; PATCH enabled=false)", c == 200 and j["enabled"] is False, c)

def sec_closure():
    # reserva del user en S2, cierre del admin que la cubre con aviso a afectados
    d = (now + dt.timedelta(days=2)).astimezone(Z).replace(hour=10, minute=0, second=0, microsecond=0).astimezone(dt.timezone.utc)
    c, j, *_ = C("user", "POST", f"/api/v1/spaces/{S2}/reservations", {"starts_at": iso(d), "ends_at": iso(d + dt.timedelta(hours=1)), "party_size": 3}); rid = (j or {}).get("reservation_id")
    chk("FE-32", "(preparación) el usuario reserva en el espacio de prueba (201)", c == 201 and rid, (c, (j or {}).get("detail")))
    if not rid: return
    uid = C("user", "GET", "/api/v1/me")[1]["user_id"]
    before = len((C("user", "GET", "/api/v1/me/notifications?limit=100")[1] or {}).get("items", []))
    cl = None
    try:
        c, j, *_ = adm("POST", f"/api/v1/spaces/{S2}/closures", {"starts_at": iso(d - dt.timedelta(minutes=30)), "ends_at": iso(d + dt.timedelta(hours=2)), "reason": "maintenance", "description": tag + " mantenimiento", "notify_affected": True})
        cl = (j or {}).get("closure_id"); chk("FE-32", "admin programa cierre por mantenimiento con notify_affected: 201 y affected_reservations >= 1", c == 201 and cl and j.get("affected_reservations", 0) >= 1, (c, j and j.get("affected_reservations"), (j or {}).get("detail")))
        time.sleep(20)
        items = (C("user", "GET", "/api/v1/me/notifications?limit=100")[1] or {}).get("items", [])
        new = [x for x in items if x["source_kind"] == "closure"]
        chk("FE-32", "el afectado recibe 1 aviso de cierre en su bandeja (con enlace al origen)", len(new) >= 1 and new[0].get("source_id"), [(x["title"], x["source_kind"]) for x in new[:2]])
        n_closure = len(new)
        c, j, *_ = C("user", "GET", "/api/v1/me/reservations"); r = next((x for x in (j or {}).get("items", []) if x["reservation_id"] == rid), None)
        chk("FE-32", "la reserva afectada queda en estado no confirmado (cancelled/released)", r is not None and r["status"] != "confirmed", r and r["status"])
        # estadísticas de reservas == registro (FE-111)
        f, t = iso(d - dt.timedelta(days=1)), iso(d + dt.timedelta(days=1))
        c, js, *_ = adm("GET", f"/api/v1/spaces/{S2}/reservation-stats?from={f}&to={t}")
        c2, jl, *_ = adm("GET", f"/api/v1/spaces/{S2}/reservations?from={f}&to={t}&limit=100"); reg = (jl or {}).get("items", [])
        by = {}
        for x in reg: by[x["status"]] = by.get(x["status"], 0) + 1
        chk("FE-111", "listado de reservas 200 (limit<=100) y estadísticas: total y por estado == conteo del registro de reservas del mismo intervalo", c == 200 and c2 == 200 and js["total"] == len(reg) and {k: v for k, v in js["by_state"].items() if v} == by, (js and (js["total"], js["by_state"]), len(reg), by))
        chk("FE-111", "el registro tiene >= 1 reserva (la prueba no es vacía)", len(reg) >= 1, len(reg))
        c, js2, *_ = C("user", "GET", f"/api/v1/spaces/{S2}/reservation-stats?from={f}&to={t}"); chk("FE-111", "user ve estadísticas (U: propias) 200", c == 200, c)
        print("   reservation-stats claves:", sorted(js))
    finally:
        if cl: c, *_ = adm("DELETE", f"/api/v1/spaces/{S2}/closures/{cl}"); chk("FE-32", "limpieza: cierre eliminado (204/200)", c in (200, 204), c)
        C("user", "POST", f"/api/v1/spaces/{S2}/reservations/{rid}/cancel")

if __name__ == "__main__":
    wanted = sys.argv[2:] or ["stats", "quality", "patterns", "goals", "audit", "consent", "notif", "reco", "report", "tasks", "recipient", "closure"]
    for w in wanted:
        print("==", w)
        try: globals()["sec_" + w]()
        except Exception as e: chk("ERR", w, False, repr(e))
    json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    print("RESUMEN", sum(r["ok"] for r in R), "/", len(R))
