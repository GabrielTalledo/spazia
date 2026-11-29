"""CP-36 (INV-09, RF-17): proveedor del modelo inaccesible → modo sin IA y plataforma completa, rama del circuito.

Medio: el proveedor real hoy rechaza la credencial (EV-067), así que cada pregunta falla de verdad sin tocar secretos.
Criterios fijados antes (application.yml: 3 fallas en 60 s abren el circuito 60 s; ADR del asistente, SPEC-019):
 K1 con 3 fallas seguidas el circuito se abre: /assistant/settings provider_status = unavailable y /assistant/quota
    mode = no_ai con reason = provider_unavailable.
 K2 con el circuito abierto, una pregunta nueva no llega al proveedor: 409 ai_unavailable (o evento error sin costo).
 K3 las fallas no consumen la cuota del user (questions_used no sube) ni cuestan (cost_usd 0).
 K4 la plataforma sigue completa: consultas guiadas y las lecturas de cada módulo responden 200 por rol.
 K5 pasado open-for (60 s) el circuito vuelve a semiabierto (provider_status available) sin reinicio.
Uso: python -X utf8 tools/measure/f4-cloud/cp36_circuit.py OUT.json"""
import json, os, sys, time
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

C = lib.call; R = []
B1 = "00000000-0000-4000-8000-00000000b001"; SP = f"/api/v1/spaces/{B1}"


def chk(k, what, ok, det=""):
    R.append({"k": k, "what": what, "ok": bool(ok), "det": str(det)[:400]}); print("OK   " if ok else "FALLA", k, what, "|", str(det)[:220])


def ask(cid):
    c, j, h, raw = C("user", "POST", f"/api/v1/assistant/conversations/{cid}/messages", {"content": "¿Cómo está la Cancha 1 ahora?", "space_id": B1}, headers={"Accept": "text/event-stream"})
    txt = raw.decode("utf8", "replace")
    code = (j or {}).get("code") if isinstance(j, dict) else next((json.loads(l[5:]).get("code") for l in txt.splitlines() if l.startswith("data:") and '"code"' in l), None)
    return c, code


op_id = C("operator", "GET", "/api/v1/me")[1]["user_id"]
C("admin", "PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": [B1]})  # precondición: operador de b001 (se revierte)
q0 = C("user", "GET", "/api/v1/assistant/quota")[1]
cid = C("user", "POST", "/api/v1/assistant/conversations", {})[1]["conversation_id"]
try:
    seq = []
    t0 = time.time()
    for i in range(3):
        seq.append(ask(cid))
    st = C("admin", "GET", "/api/v1/assistant/settings")[1].get("provider_status")
    q = C("user", "GET", "/api/v1/assistant/quota")[1]
    chk("K1", "3 fallas reales del proveedor", all(c == 200 and code == "provider_unavailable" for c, code in seq), seq)
    chk("K1", "circuito abierto: provider_status unavailable", st == "unavailable", st)
    chk("K1", "quota: mode no_ai, reason provider_unavailable", q.get("mode") == "no_ai" and q.get("reason") == "provider_unavailable", {k: q.get(k) for k in ("mode", "reason")})
    c, code = ask(cid)
    chk("K2", "pregunta con circuito abierto no llega al proveedor (409 ai_unavailable)", c == 409 and code in ("ai_unavailable", "provider_unavailable"), (c, code))
    chk("K3", "las fallas no consumen la cuota del user", q.get("questions_used") == q0.get("questions_used"), (q0.get("questions_used"), q.get("questions_used")))
    reads = [("user", "POST", "/api/v1/assistant/guided-queries/current_conditions", {"space_id": B1}),
             ("user", "GET", "/api/v1/spaces", None), ("user", "GET", f"{SP}/current", None), ("user", "GET", f"{SP}/notices", None),
             ("user", "GET", "/api/v1/me/reservations?limit=5", None), ("user", "GET", "/api/v1/space-conditions", None),
             ("operator", "GET", f"{SP}/alerts", None), ("operator", "GET", f"{SP}/reports?limit=5", None), ("operator", "GET", f"{SP}/daily-ops-reports", None),
             ("admin", "GET", "/api/v1/nodes", None), ("admin", "GET", "/api/v1/costs", None), ("admin", "GET", "/api/v1/feature-switches", None)]
    res = [(r, p, C(r, m, p, b)[0]) for r, m, p, b in reads]
    chk("K4", "consultas guiadas y lecturas por módulo 200 con el circuito abierto", all(s == 200 for *_, s in res), res)
    t_open = time.time()
    while time.time() - t_open < 120:
        if C("admin", "GET", "/api/v1/assistant/settings")[1].get("provider_status") == "available": break
        time.sleep(5)
    chk("K5", "el circuito vuelve a available sin reinicio (≤ 60 s + margen)", C("admin", "GET", "/api/v1/assistant/settings")[1].get("provider_status") == "available", round(time.time() - t0, 1))
    fr = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(t0 - 60)); to = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() + 60))
    calls = C("admin", "GET", f"/api/v1/assistant/calls?from={fr}&to={to}")[1].get("items", [])
    chk("K3", "las llamadas fallidas cuestan 0 USD", all(x.get("cost_usd") == 0 for x in calls), [(x["status"], x["cost_usd"]) for x in calls])
finally:
    C("user", "DELETE", f"/api/v1/assistant/conversations/{cid}")
    C("admin", "PUT", f"/api/v1/users/{op_id}/space-assignments", {"space_ids": []})
    json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    print(f"TOTAL {sum(r['ok'] for r in R)}/{len(R)}")
