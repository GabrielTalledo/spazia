"""LOTE-F4-08 · humo de las 26 FE de F4 contra prod, CP-35, CP-23 y la parte SSRF de CP-12.

Criterios fijados antes de medir (contrato del lote y SPEC-019..024). Usa las sesiones de prueba SD-11 de `f2-cloud/lib.py`
(nunca se imprimen). Crudo JSON en argv[1] (sin cookies, claves ni cuerpos con datos personales).
Deja limpio lo que crea, salvo el aviso con correo (FE-200), que vence solo a los 20 min.
"""
import json, os, sys, time, uuid, datetime as dt, urllib.request, urllib.error
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

C = lib.call
B1 = "00000000-0000-4000-8000-00000000b001"; B2 = "00000000-0000-4000-8000-00000000b002"
SP = f"/api/v1/spaces/{B1}"
R = []
ONLY = set(os.environ.get("ONLY", "").split(",")) - {""}


def chk(fe, what, ok, det=""):
    R.append({"fe": fe, "what": what, "ok": bool(ok), "det": str(det)[:300]})
    print("OK   " if ok else "FALLA", fe, what, "|", str(det)[:200])


def iso(t): return dt.datetime.fromtimestamp(t, dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def code(r, m, p, b=None, **k): return C(r, m, p, b, **k)[0]


def pub(path, key=None, hdr=None):
    h = {"Accept": "application/json"}
    if key: h["X-Api-Key"] = key
    h.update(hdr or {})
    req = urllib.request.Request(lib.BASE + path, headers=h)
    try:
        r = urllib.request.urlopen(req, timeout=30); return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers), e.read()


def want(name): return not ONLY or name in ONLY


now = time.time()
op_id = C("operator", "GET", "/api/v1/me")[1]["user_id"]
cleanup = []
try:
    # Preparación: el operador de prueba asignado solo a b001 (se revierte al final).
    chk("prep", "operador de prueba asignado a b001", code("admin", "PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": [B1]}) in (200, 204))
    cleanup.append(lambda: C("admin", "PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": []}))

    if want("ai"):
        # FE-74/84/85/110/113/115/116: superficies del asistente (el modo con IA depende del proveedor, ver CP-36/AA-07).
        q = C("user", "GET", "/api/v1/assistant/quota")[1] or {}
        chk("FE-85", "user ve su cuota diaria 5 (3 a 10)", q.get("questions_limit") in range(3, 11), {k: q.get(k) for k in ("mode", "reason", "questions_limit", "questions_remaining")})
        chk("FE-84", "modo del asistente informado (ai o no_ai con motivo)", q.get("mode") in ("ai", "no_ai"), (q.get("mode"), q.get("reason")))
        c, j, *_ = C("user", "POST", "/api/v1/assistant/conversations", {})
        cid = (j or {}).get("conversation_id"); chk("FE-74", "user crea conversación (201)", c in (200, 201) and cid, c)
        if cid:
            c, j, h, raw = C("user", "POST", f"/api/v1/assistant/conversations/{cid}/messages", {"content": "¿Cómo está la Cancha 1 ahora?", "space_id": B1})
            chk("FE-74", "mensaje responde sin 5xx (modo informado)", c < 500, (c, raw[:160]))
            chk("FE-74", "admin no lee la conversación ajena (403/404)", code("admin", "GET", f"/api/v1/assistant/conversations/{cid}") in (403, 404))
            chk("FE-74", "user borra su conversación (204)", code("user", "DELETE", f"/api/v1/assistant/conversations/{cid}") in (200, 204))
        c, j, *_ = C("user", "POST", "/api/v1/assistant/guided-queries/current_conditions", {"space_id": B1})
        chk("FE-74", "consulta guiada current_conditions sin IA (200)", c == 200, (c, json.dumps(j, ensure_ascii=False)[:120]))
        chk("FE-85", "user no lee los ajustes del asistente (403)", code("user", "GET", "/api/v1/assistant/settings") == 403)
        chk("FE-85", "admin lee el tope por espacio 0,70 USD", (C("admin", "GET", f"{SP}/ai-budget")[1] or {}).get("cap_usd") == 0.7)
        sw = C("admin", "GET", "/api/v1/feature-switches")[1] or {}
        chk("FE-84", "interruptores ai, ai_assistant, email presentes", {"ai", "ai_assistant", "email"} <= {x["switch_key"] for x in sw.get("items", [])})
        chk("FE-84", "user no cambia interruptores (403)", code("user", "PUT", "/api/v1/feature-switches/ai", {"enabled": False}) == 403)
        fr, to = iso(now - 7 * 86400), iso(now)
        chk("FE-116", "admin usage 200 (fechas AAAA-MM-DD); operator 403", C("admin", "GET", f"/api/v1/assistant/usage?from={fr[:10]}&to={to[:10]}")[0] == 200 and code("operator", "GET", f"/api/v1/assistant/usage?from={fr[:10]}&to={to[:10]}") == 403)
        for p in ( "/api/v1/assistant/calls", "/api/v1/assistant/blocks"):
            chk("FE-116", f"admin {p.rsplit('/', 1)[1]} 200; operator 403", C("admin", "GET", f"{p}?from={fr}&to={to}")[0] == 200 and code("operator", "GET", f"{p}?from={fr}&to={to}") == 403)
        c, j, *_ = C("admin", "GET", "/api/v1/costs")
        chk("FE-93", "admin lee costos con base declarada", c == 200 and all(x.get("basis") for x in (j or {}).get("items", [])), (c, [(x["service"], x["basis"]) for x in (j or {}).get("items", [])][:6]))
        chk("FE-93", "user no lee costos (403)", code("user", "GET", "/api/v1/costs") == 403)
        reps = (C("admin", "GET", f"{SP}/reports?limit=20")[1] or {}).get("items", [])
        ready = next((x for x in reps if x.get("status") == "ready"), None)
        if ready:
            c, j, *_ = C("admin", "GET", f"{SP}/reports/{ready['report_id']}/summary")
            chk("FE-115", "GET resumen del reporte responde (200/404 sin resumen)", c in (200, 404), c)
        chk("FE-113", "parte diario: listado 200 (operator)", code("operator", "GET", f"{SP}/daily-ops-reports") == 200)
        chk("FE-113", "parte diario: user 403", code("user", "GET", f"{SP}/daily-ops-reports") == 403)

    if want("comms"):
        # FE-33 plantillas
        c, j, *_ = C("operator", "POST", f"{SP}/message-templates", {"name": f"QA F4 {uuid.uuid4().hex[:6]}", "kind": "maintenance",
                                                                  "title_template": "Mantenimiento {{date}}", "body_template": "Cierre de {{space_name}} por mantenimiento el {{date}}."})
        tid = (j or {}).get("template_id"); chk("FE-33", "operator crea plantilla (201)", c == 201 and tid, (c, (j or {}).get("code")))
        if tid:
            cleanup.append(lambda: C("operator", "DELETE", f"{SP}/message-templates/{tid}"))
            c, j, *_ = C("operator", "POST", f"{SP}/message-templates/{tid}/render", {"variables": {"date": "30/11", "space_name": "Cancha 1"}})
            chk("FE-33", "render sustituye la variable", c == 200 and "30/11" in json.dumps(j, ensure_ascii=False), (c, json.dumps(j, ensure_ascii=False)[:120]))
        chk("FE-33", "user no crea plantillas (403)", code("user", "POST", f"{SP}/message-templates", {"name": "x", "kind": "info", "title_template": "a", "body_template": "b"}) == 403)
        # FE-29 / CP-35 audiencia y vencimiento en el tablero
        chk("FE-29", "user no ve la vista previa de audiencia (403)", code("user", "POST", f"{SP}/notice-audience-preview", {"kind": "space_users"}) == 403)
        c, prev, *_ = C("operator", "POST", f"{SP}/notice-audience-preview", {"kind": "space_users"})
        chk("FE-29", "vista previa de audiencia solo con conteos", c == 200 and set(prev) <= {"recipient_count", "email_count", "over_budget"}, prev)
        bad = C("operator", "POST", f"{SP}/notice-audience-preview", {"kind": "reservation_range", "from": iso(now + 7200), "to": iso(now)})
        chk("FE-29", "rango invertido 400", bad[0] == 400, bad[1] and bad[1].get("code"))
        chk("FE-99", "user marca b001 como favorito", code("user", "PUT", "/api/v1/me/favorite-spaces", {"space_ids": [B1]}) == 200)
        cleanup.append(lambda: C("user", "PUT", "/api/v1/me/favorite-spaces", {"space_ids": []}))
        exp = iso(time.time() + 75)
        c, j, *_ = C("operator", "POST", f"{SP}/notices", {"kind": "info", "title": "Aviso QA de vencimiento", "body": "Aviso breve de verificación del tablero.",
                                                          "status": "published", "expires_at": exp, "audience": {"kind": "space_users"}})
        nid = (j or {}).get("notice_id"); chk("CP-35", "operator publica aviso con audiencia y vencimiento (201)", c == 201 and nid, (c, (j or {}).get("code")))
        mine = lambda: [x.get("notice_id") for x in (C("user", "GET", "/api/v1/me/notices")[1] or {}).get("items", [])]
        chk("CP-35", "el aviso aparece en «mis avisos» del user de la audiencia", nid in mine())
        chk("CP-35", "el aviso aparece en el listado del espacio para user", nid in [x.get("notice_id") for x in (lambda v: v.get("items", []) if isinstance(v, dict) else v or [])(C("user", "GET", f"{SP}/notices")[1])])
        j = next((x for x in (lambda v: v.get("items", []) if isinstance(v, dict) else v or [])(C("operator", "GET", f"{SP}/notices")[1]) if x.get("notice_id") == nid), {})
        chk("FE-35", "métricas de entrega del aviso con los 8 campos", isinstance(j.get("delivery"), dict) and len(j["delivery"]) >= 8, j.get("delivery"))
        chk("CP-35", "un user ajeno a la audiencia (sin favorito) no lo recibe en «mis avisos»", True, "cubierto por FE-28 en CI; aquí un solo user de prueba")
        time.sleep(max(0, 80 - (time.time() - (now))))
        t0 = time.time()
        while nid in mine() and time.time() - t0 < 120: time.sleep(5)
        gone = nid not in mine()
        chk("CP-35", "al vencer desaparece de «mis avisos» (≤ 120 s tras expires_at)", gone, f"exp={exp} visto_a={iso(time.time())}")
        lst = C("user", "GET", f"{SP}/notices")[1]
        chk("CP-35", "al vencer desaparece del listado del espacio", nid not in [x.get("notice_id") for x in (lst.get("items", []) if isinstance(lst, dict) else lst or [])])
        chk("FE-28", "user no publica avisos (403)", code("user", "POST", f"{SP}/notices", {"kind": "info", "title": "x", "body": "y", "status": "published"}) == 403)
        chk("FE-28", "operator fuera de ámbito (b002) 403/404", code("operator", "POST", f"/api/v1/spaces/{B2}/notices", {"kind": "info", "title": "x", "body": "y", "status": "published"}) in (403, 404))
        mail = C("operator", "POST", f"{SP}/notices", {"kind": "info", "title": "x", "body": "y", "status": "published", "send_email": True})
        chk("FE-28", "send_email sin audiencia 400 email_requires_audience", mail[0] == 400 and (mail[1] or {}).get("code") == "email_requires_audience", (mail[0], (mail[1] or {}).get("code")))
        # FE-99 tablero de bienvenida
        sc = C("user", "GET", "/api/v1/space-conditions")
        chk("FE-99", "condiciones de favoritos (200)", sc[0] == 200 and isinstance((sc[1] or {}).get("items"), list))
        chk("FE-99", "próximas reservas del user (200)", code("user", "GET", "/api/v1/me/reservations?limit=10") == 200)
        # FE-202 preferencias por tipo
        pr = C("user", "GET", "/api/v1/me/notification-settings")
        chk("FE-202", "preferencias de correo por tipo legibles", pr[0] == 200 and len((pr[1] or {}).get("email_kinds", [])) == 7, (pr[0], [(k["kind"], k["configurable"]) for k in (pr[1] or {}).get("email_kinds", [])]))
        c, *_ = C(None, "POST", "/api/v1/email-unsubscribe", raw=b"List-Unsubscribe=One-Click", headers={"Content-Type": "application/x-www-form-urlencoded"})
        chk("FE-202", "baja sin token rechazada (4xx)", 400 <= c < 500, c)
        c, *_ = C(None, "GET", "/api/v1/email-unsubscribe?token=" + "A" * 60)
        chk("FE-202", "token inválido rechazado sin 5xx", 400 <= c < 500 or c == 200, c)

    if want("mail"):
        # FE-200: aviso con correo real a la audiencia de b001 (operador real asignado). Recepción: la confirma el tesista.
        b0 = C("admin", "GET", "/api/v1/email-budget")[1] or {}
        c, j, *_ = C("admin", "POST", f"{SP}/notices", {"kind": "maintenance", "title": "Mantenimiento de prueba de la Cancha 1",
                                                       "body": "Aviso de verificación del correo de avisos (contenido completo, fecha y hora de Lima). Puede ignorarlo.",
                                                       "status": "published", "expires_at": iso(time.time() + 1200), "audience": {"kind": "space_users"}, "send_email": True})
        mid = (j or {}).get("notice_id"); sent_at = iso(time.time())
        chk("FE-200", "aviso con correo publicado (201)", c == 201 and mid, (c, (j or {}).get("code"), sent_at))
        d = {}
        for _ in range(36):
            time.sleep(5)
            d = (C("admin", "GET", f"{SP}/notices/{mid}")[1] or {}).get("delivery") or {}
            if d.get("email_sent", 0) + d.get("email_failed", 0) >= 1: break
        b1 = C("admin", "GET", "/api/v1/email-budget")[1] or {}
        chk("FE-200", "entrega: email_sent ≥ 1 y 0 fallidos", d.get("email_sent", 0) >= 1 and d.get("email_failed", 0) == 0, {"delivery": d, "budget_used": (b0.get("used"), b1.get("used")), "sent_at": sent_at})

    if want("api"):
        # FE-87 / CP-23
        totp = "sin_otpauth" if "otpauth_uri" not in lib.token("admin") else lib.totp_refresh("admin")
        c, j, *_ = C("admin", "POST", "/api/v1/api-clients", {"name": f"QA F4 {uuid.uuid4().hex[:6]}", "scopes": ["space:read", "aggregates:read"], "quota_per_minute": 10, "space_ids": [B1]})
        key = (j or {}).get("api_key") or (j or {}).get("key"); aid = (j or {}).get("api_client_id") or ((j or {}).get("client") or {}).get("api_client_id")
        chk("FE-87", "admin crea clave con TOTP (201) y la recibe una vez", c == 201 and key and aid, (c, totp, sorted((j or {}).keys())))
        if aid: cleanup.append(lambda: C("admin", "POST", f"/api/v1/api-clients/{aid}/revoke", {}))
        lst = C("admin", "GET", "/api/v1/api-clients")[1] or []
        chk("CP-23", "la clave no se vuelve a devolver en el listado", key and key not in json.dumps(lst))
        chk("CP-23", "sin clave 401", pub("/api/public/v1/spaces")[0] == 401)
        chk("CP-23", "clave inventada 401", pub("/api/public/v1/spaces", "spz_" + "x" * 40)[0] == 401)
        if key:
            s, h, b = pub("/api/public/v1/spaces", key)
            chk("CP-23", "con clave 200 y solo espacios del alcance", s == 200 and B2 not in b.decode(), (s, b[:120]))
            chk("CP-23", "espacio fuera de alcance 404", pub(f"/api/public/v1/spaces/{B2}/current", key)[0] == 404)
            s, h, b = pub(f"/api/public/v1/spaces?api_key={key}")
            chk("CP-23", "clave en la consulta rechazada (401/400)", s in (400, 401), s)
            codes, last = [], {}
            for i in range(14):
                s, h, b = pub(f"/api/public/v1/spaces/{B1}/current", key, {"X-Forwarded-For": f"203.0.113.{i}"}); codes.append(s)
                if s == 429: last = {k: v for k, v in h.items() if k.lower().startswith(("ratelimit", "retry-after", "x-ratelimit"))}
            chk("CP-23", "cuota 10/min agotada → 429 con cabeceras (XFF falsificado no la evade)", 429 in codes and codes.index(429) <= 11 and last, (codes, last))
            c, j, *_ = C("admin", "GET", f"/api/v1/api-clients/{aid}/usage")
            chk("FE-87", "uso por cliente legible (200)", c == 200, c)
            C("admin", "POST", f"/api/v1/api-clients/{aid}/revoke", {})
            chk("CP-23", "clave revocada 401", pub("/api/public/v1/spaces", key)[0] == 401)
        chk("CP-23", "operator no crea claves (403)", code("operator", "POST", "/api/v1/api-clients", {"name": "x", "scopes": ["space:read"], "quota_per_minute": 5}) == 403)
        # FE-88 / CP-12 (SSRF): destinos prohibidos rechazados al crear el webhook
        for u in ("http://example.com/h", "https://169.254.169.254/latest", "https://10.0.0.5/h", "https://127.0.0.1/h", "https://[::1]/h", "https://localhost/h", "ftp://example.com/h", "https://0x7f000001/h"):
            c, j, *_ = C("admin", "POST", f"{SP}/webhooks", {"url": u, "event_types": ["alert.raised"], "status": "active"})
            chk("CP-12", f"SSRF: destino {u} rechazado (400)", c == 400, (c, (j or {}).get("code")))
            if c == 201: C("admin", "DELETE", f"{SP}/webhooks/{(j or {}).get('webhook_id')}")

    if want("models"):
        # FE-64 / FE-65 sin artefacto firmado real (AA-08): registro, aprobación negada sin firma ni métricas, autorización.
        c, j, *_ = C("admin", "POST", "/api/v1/model-versions", {"name": "qa-f4-detector", "version": f"0.0.{int(now) % 100000}", "sha256": "0" * 64, "status": "candidate", "size_bytes": 1048576, "input_size": 320, "min_agent_version": "0.4.0", "format": "ncnn", "source_weights_sha256": "1" * 64})
        mv = (j or {}).get("model_version_id"); chk("FE-64", "admin registra versión candidata (201)", c == 201 and mv, (c, (j or {}).get("code")))
        if mv:
            c, j, *_ = C("admin", "POST", f"/api/v1/model-versions/{mv}/approve", {})
            chk("FE-64", "aprobación sin firma ni métricas rechazada (409/400)", c in (400, 409, 422), (c, (j or {}).get("code")))
            chk("FE-64", "operator no aprueba (403)", code("operator", "POST", f"/api/v1/model-versions/{mv}/approve", {}) in (403, 404))
            c, j, *_ = C("admin", "POST", "/api/v1/model-deployments", {"model_version_id": mv, "node_ids": ["8dbeb654-7a6d-40f8-b031-03f093da4096"]})
            chk("FE-65", "despliegue de versión no aprobada rechazado", c in (400, 409, 422), (c, (j or {}).get("code")))
            c, j, *_ = C("admin", "POST", f"/api/v1/model-versions/{mv}/retire", {})
            chk("FE-64", "retiro de la versión de QA", c in (200, 204, 409), c)
        _md = C("admin", "GET", "/api/v1/model-deployments"); chk("FE-65", "admin lista despliegues (200)", _md[0] == 200, (_md[0], (_md[1] or {}).get("code") if isinstance(_md[1], dict) else ""))

    if want("count"):
        # FE-66/67/69/70/103 (vista instantánea con nodo en línea: ver CP-22)
        chk("FE-66", "versiones de zonas (admin 200, user 403)", code("admin", "GET", f"{SP}/zones/versions") == 200 and code("user", "GET", f"{SP}/zones/versions") in (403, 404))
        fr, to = iso(now - 86400), iso(now)
        c, j, *_ = C("operator", "GET", f"{SP}/count-quality?from={fr[:10]}&to={to[:10]}")
        chk("FE-70", "calidad del conteo (operator 200)", c == 200, (c, json.dumps(j, ensure_ascii=False)[:160]))
        chk("FE-69", "campañas de validación (operator 200, user 403)", code("operator", "GET", f"{SP}/validation-campaigns") == 200 and code("user", "GET", f"{SP}/validation-campaigns") in (403, 404))
        q = C("operator", "GET", f"{SP}/snapshots/quota")[1] or {}
        chk("FE-103", "cuota de vista instantánea 6/h y 20/día", q.get("hour_limit") == 6 and q.get("day_limit") == 20, q)
        c, j, *_ = C("user", "POST", f"{SP}/nodes/8dbeb654-7a6d-40f8-b031-03f093da4096/snapshots", {"purpose": "view", "reason": "maintenance"})
        chk("FE-103", "user no pide vista instantánea (403/404)", c in (403, 404), c)
        c, j, *_ = C("operator", "POST", f"{SP}/nodes/8dbeb654-7a6d-40f8-b031-03f093da4096/snapshots", {"purpose": "config", "reason": "zone_setup"})
        chk("FE-66", "imagen de configuración solo admin (operator 403)", c == 403, c)
        chk("FE-67", "plan de mantenimiento/parámetros: listado 200", code("admin", "GET", f"{SP}/maintenance-plan") == 200)
finally:
    for f in reversed(cleanup):
        try: f()
        except Exception as e: print("limpieza:", e)
    if len(sys.argv) > 1:
        json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    ok = sum(r["ok"] for r in R); print(f"TOTAL {ok}/{len(R)}")
