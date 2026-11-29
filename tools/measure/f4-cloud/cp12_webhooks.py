"""CP-12 (RNF-23) webhooks: firma, reintentos e idempotencia contra prod con el receptor de QA (Lambda URL).

Criterios fijados antes de medir (04 Anexo A CP-12; contrato `webhooks.spaceEvent`, D-16/D-23; application.yml backoff
60s,300s,1800s, 4 intentos, tolerancia 300 s):
 C1 cada entrega lleva webhook-id, webhook-timestamp (10 dígitos) y webhook-signature `v1,<base64 44>`, cuerpo CloudEvent.
 C2 la firma HMAC-SHA256(secreto, "id.timestamp.cuerpo") verifica con el secreto mostrado al crear; no con uno inventado.
 C3 el timestamp está a ≤ 300 s de la recepción.
 C4 receptor 500 en el 1.er intento → reintento tras ≈ 60 s (±10 %, + sondeo 10 s) y entrega `delivered` con attempts = 2.
 C5 idempotencia: el reintento y la re-entrega conservan el mismo webhook-id (= id del CloudEvent = event_id).
 C6 receptor siempre 503 → `retrying` con next_attempt_at creciente; el borrado con entregas pendientes → 409.
 C7 rotar el secreto: las entregas siguientes verifican con el nuevo y no con el anterior.
El secreto vive solo en memoria; el crudo guarda resultados, no secretos ni firmas.
Uso: python -X utf8 tools/measure/f4-cloud/cp12_webhooks.py OUT.json"""
import base64, hashlib, hmac, json, os, re, subprocess, sys, time
sys.path.insert(0, os.path.dirname(__file__))
import sessions  # noqa: E402
lib = sessions.lib
C = lib.call
B1 = "00000000-0000-4000-8000-00000000b001"; SP = f"/api/v1/spaces/{B1}"
URL = "https://gvmugl6fp5yb65mgyfrny2jmfu0jtjrx.lambda-url.us-east-1.on.aws"
R = []; T0 = int(time.time() * 1000)


def chk(c, what, ok, det=""):
    R.append({"c": c, "what": what, "ok": bool(ok), "det": str(det)[:400]}); print("OK   " if ok else "FALLA", c, what, "|", str(det)[:220])


def logs(since):
    out = subprocess.run(sessions.AWS + ["logs", "filter-log-events", "--log-group-name", "/aws/lambda/tesis-spazia-qa-webhook",
                                         "--start-time", str(since), "--filter-pattern", '"cp12"', "--query", "events[].message", "--output", "json"],
                         capture_output=True, text=True, env=sessions.ENV)
    ev = []
    for m in json.loads(out.stdout or "[]"):
        try: ev.append(json.loads(m[m.index("{"):]))
        except Exception: pass
    return ev


def sig_ok(secret, e, form="spec", tamper=False):
    """form=spec: SPEC-022 §110 (normativa) HMAC(secreto UTF-8, ts.cuerpo); form=contract: texto de spazia-api.openapi
    webhooks.spaceEvent (id.ts.cuerpo, [SUPUESTO]). Se prueba también la clave sin prefijo y en base64."""
    key = secret.split("_", 1)[1] if secret.startswith("whsec_") else secret
    cands = [secret.encode(), key.encode()]
    try: cands.append(base64.urlsafe_b64decode(key + "=" * (-len(key) % 4)))
    except Exception: pass
    body = e["body"] + (" " if tamper else "")
    msg = (f"{e['webhook_id']}.{e['webhook_timestamp']}.{body}" if form == "contract" else f"{e['webhook_timestamp']}.{body}").encode()
    got = (e.get("webhook_signature") or "").split(",", 1)[-1]
    return any(hmac.compare_digest(base64.b64encode(hmac.new(k, msg, hashlib.sha256).digest()).decode(), got) for k in cands)


def create(path):
    c, j, *_ = C("admin", "POST", f"{SP}/webhooks", {"url": URL + path, "event_types": ["webhook.ping", "alert.opened"], "status": "active", "description": f"QA CP-12 {path}"})
    return c, j or {}


def deliveries(wid):
    j = C("admin", "GET", f"{SP}/webhooks/{wid}/deliveries")[1]
    return j.get("items", []) if isinstance(j, dict) else (j or [])


def wait_state(wid, did, states, limit):
    t = time.time(); d = {}
    while time.time() - t < limit:
        d = next((x for x in deliveries(wid) if x["webhook_delivery_id"] == did), {})
        if d.get("state") in states: break
        time.sleep(5)
    return d


made = {}
try:
    sessions.reissue(("admin",))
    for p in ("/ok", "/flaky", "/fail"):
        c, j = create(p)
        chk("prep", f"crear webhook {p} (201, secreto una vez)", c == 201 and j.get("secret"), (c, j.get("code"), sorted(k for k in j if k != "secret")))
        if c == 201: made[p] = j
    ok, fl, fa = made["/ok"], made["/flaky"], made["/fail"]
    lst = json.dumps(C("admin", "GET", f"{SP}/webhooks")[1])
    chk("C2", "el secreto no se vuelve a devolver en el listado", all(m["secret"] not in lst for m in made.values()))
    tests = {}
    for p, m in made.items():
        c, j, *_ = C("admin", "POST", f"{SP}/webhooks/{m['webhook_id']}/test", {})
        chk("prep", f"prueba {p} encolada (202)", c == 202, (c, (j or {}).get("state")))
        tests[p] = (j or {})
    d_ok = wait_state(ok["webhook_id"], tests["/ok"].get("webhook_delivery_id"), ("delivered", "dead"), 90)
    chk("C1", "/ok entregado en el 1.er intento", d_ok.get("state") == "delivered" and d_ok.get("attempts") == 1, d_ok)
    d_fl = wait_state(fl["webhook_id"], tests["/flaky"].get("webhook_delivery_id"), ("delivered", "dead"), 150)
    chk("C4", "/flaky: 500 y luego delivered con attempts = 2", d_fl.get("state") == "delivered" and d_fl.get("attempts") == 2, d_fl)
    d_fa = next((x for x in deliveries(fa["webhook_id"]) if x["webhook_delivery_id"] == tests["/fail"].get("webhook_delivery_id")), {})
    chk("C6", "/fail en retrying con next_attempt_at y last_status 503", d_fa.get("state") == "retrying" and d_fa.get("next_attempt_at") and d_fa.get("last_status") == 503, d_fa)
    # Re-entrega de la de /ok: nueva entrega, mismo event_id.
    c, j, *_ = C("admin", "POST", f"{SP}/webhooks/{ok['webhook_id']}/deliveries/{d_ok.get('webhook_delivery_id')}/redeliver", {})
    chk("C5", "re-entrega crea entrega nueva con el mismo event_id (202/201)", c in (200, 201, 202) and (j or {}).get("event_id") == d_ok.get("event_id") and (j or {}).get("webhook_delivery_id") != d_ok.get("webhook_delivery_id"), (c, (j or {}).get("event_id") == d_ok.get("event_id")))
    rd = (j or {}).get("webhook_delivery_id")
    wait_state(ok["webhook_id"], rd, ("delivered", "dead"), 90)
    # Rotación del secreto en /ok y nueva prueba
    c, j, *_ = C("admin", "POST", f"{SP}/webhooks/{ok['webhook_id']}/rotate-secret", {})
    new_secret = (j or {}).get("secret"); chk("C7", "rotar secreto (200, nuevo secreto una vez)", c in (200, 201) and new_secret and new_secret != ok["secret"], c)
    c, j, *_ = C("admin", "POST", f"{SP}/webhooks/{ok['webhook_id']}/test", {}); rot = (j or {}).get("webhook_delivery_id")
    wait_state(ok["webhook_id"], rot, ("delivered", "dead"), 90)
    c, j, *_ = C("admin", "DELETE", f"{SP}/webhooks/{fa['webhook_id']}")
    chk("C6", "borrar con entregas pendientes → 409", c == 409, (c, (j or {}).get("code")))
    time.sleep(10)
    ev = logs(T0)
    by = lambda p: [e for e in ev if e["path"].endswith(p)]
    eo, ef, ea = by("/ok"), by("/flaky"), by("/fail")
    chk("C1", "recepciones registradas (/ok ≥ 3, /flaky = 2, /fail ≥ 1)", len(eo) >= 3 and len(ef) == 2 and len(ea) >= 1, (len(eo), len(ef), len(ea)))
    allv = eo + ef + ea
    fmt = all(re.fullmatch(r"[0-9]{10}", e["webhook_timestamp"] or "") and re.fullmatch(r"v1,[A-Za-z0-9+/=]{44}", e["webhook_signature"] or "") and e["webhook_id"] for e in allv)
    chk("C1", "cabeceras webhook-id/timestamp/signature con el formato del contrato", fmt, len(allv))
    ce = all((lambda b: b.get("specversion") == "1.0" and b.get("id") and b.get("type") and b.get("source"))(json.loads(e["body"])) for e in allv)
    chk("C1", "cuerpo CloudEvent 1.0 (specversion, id, type, source) y content-type cloudevents", ce and all("cloudevents" in (e["content_type"] or "") for e in allv), {e["content_type"] for e in allv})
    sec = {"/ok": ok["secret"], "/flaky": fl["secret"], "/fail": fa["secret"]}
    pre = [e for e in eo if int(e["webhook_timestamp"]) * 1000 < (T0 + 10**12)]
    eo_sorted = sorted(eo, key=lambda e: e["received_ms"])
    v_old = [sig_ok(ok["secret"], e) for e in eo_sorted]; v_new = [sig_ok(new_secret, e) for e in eo_sorted]
    chk("C2", "firmas de /flaky y /fail verifican con su secreto (SPEC-022 §110: ts.cuerpo)", all(sig_ok(fl["secret"], e) for e in ef) and all(sig_ok(fa["secret"], e) for e in ea))
    chk("C2-contrato", "firmas verifican con el texto del contrato OpenAPI (id.ts.cuerpo)", all(sig_ok(fl["secret"], e, "contract") for e in ef) and all(sig_ok(fa["secret"], e, "contract") for e in ea))
    chk("C2", "con un byte cambiado en el cuerpo no verifica", not any(sig_ok(fl["secret"], e, tamper=True) for e in ef))
    chk("C2", "ninguna firma verifica con un secreto inventado", not any(sig_ok("whsec_" + base64.b64encode(os.urandom(24)).decode(), e) for e in allv))
    chk("C7", "antes de rotar verifican con el secreto viejo; después solo con el nuevo", v_old[:-1] == [True] * (len(eo_sorted) - 1) and v_new[-1] and not v_old[-1], (v_old, v_new))
    chk("C3", "timestamp a ≤ 300 s de la recepción", all(abs(e["received_ms"] / 1000 - int(e["webhook_timestamp"])) <= 300 for e in allv), max(abs(e["received_ms"] / 1000 - int(e["webhook_timestamp"])) for e in allv))
    chk("C5", "reintento de /flaky con el mismo webhook-id", len({e["webhook_id"] for e in ef}) == 1, len(ef))
    gap = (max(e["received_ms"] for e in ef) - min(e["received_ms"] for e in ef)) / 1000 if len(ef) == 2 else None
    chk("C4", "espera del reintento ≈ 60 s (54–76 s con jitter y sondeo)", gap and 54 <= gap <= 76, gap)
    cid = lambda e: json.loads(e["body"]).get("id")
    chk("C5", "re-entrega de /ok con el mismo id de CloudEvent (= event_id, clave de idempotencia SPEC-022 §101)", cid(eo_sorted[0]) == cid(eo_sorted[1]) == d_ok.get("event_id"), [str(cid(e))[:8] for e in eo_sorted])
    chk("C5-contrato", "webhook-id igual al id del CloudEvent (texto OpenAPI)", all(e["webhook_id"] == cid(e) for e in allv), [(e["webhook_id"][:8], str(cid(e))[:8]) for e in eo_sorted])
    chk("C5", "webhook-id = webhook_delivery_id (SPEC-022 §110)", eo_sorted[0]["webhook_id"] == d_ok.get("webhook_delivery_id") and eo_sorted[1]["webhook_id"] == rd)
    chk("C4", "/flaky: el receptor vio 500 y luego 200", [e["status"] for e in sorted(ef, key=lambda e: e["received_ms"])] == [500, 200])
finally:
    json.dump({"t0_ms": T0, "webhooks": {p: m.get("webhook_id") for p, m in made.items()}, "checks": R}, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    print(f"TOTAL {sum(r['ok'] for r in R)}/{len(R)}", {p: m.get("webhook_id") for p, m in made.items()})
