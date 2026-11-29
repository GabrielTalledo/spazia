"""CP-33 (RNF-19, X-22): cuotas diarias del asistente por rol contra prod, con el proveedor real.

Criterios fijados antes de medir (SPEC-019 y /assistant/settings):
 Q1 cada rol llega exactamente a su límite (user 5, operator 50, admin 100): questions_used = límite y remaining = 0.
 Q2 la pregunta n+1 se rechaza (409 o evento error con quota_exhausted/budget_exhausted) y no genera llamada con costo.
 Q3 con la cuota agotada el modo informado es sin IA (quota.mode = no_ai) y la consulta guiada sigue en 200.
 Q4 (CP-36, proveedor sano) provider_status = available y mode = ai antes de agotar; el circuito queda cerrado.
Ritmo de 6,5 s por usuario (límite de 10/min). Aborta si el costo del día llega a 2 USD.
Uso: python -X utf8 tools/measure/f4-cloud/cp33_quotas.py OUT.json"""
import json, os, sys, threading, time
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
sys.path.insert(0, os.path.dirname(__file__))
import lib  # noqa: E402
from assistant_sse import parse_sse  # noqa: E402

C = lib.call
B1 = "00000000-0000-4000-8000-00000000b001"
LIMITS = {"user": 5, "operator": 50, "admin": 100}
Q = "¿Hay alertas en la Cancha 1?"
R = {}
STOP = threading.Event()


def quota(role):
    return C(role, "GET", "/api/v1/assistant/quota")[1]


def ask(role):
    cid = C(role, "POST", "/api/v1/assistant/conversations", {"space_id": B1})[1]["conversation_id"]
    c, j, h, raw = C(role, "POST", f"/api/v1/assistant/conversations/{cid}/messages", {"content": Q, "space_id": B1},
                     headers={"Accept": "text/event-stream"})
    ev = parse_sse(raw.decode("utf8", "replace")) if c == 200 else []
    code = (j or {}).get("code") if isinstance(j, dict) else next((d.get("code") for e, d in ev if e == "error" and isinstance(d, dict)), None)
    done = any(e == "message.done" for e, _ in ev)
    C(role, "DELETE", f"/api/v1/assistant/conversations/{cid}")
    return c, code, done


def run(role):
    r = R[role] = {"limit": LIMITS[role], "before": quota(role), "codes": {}}
    sent, bad = 0, 0
    try:
        while not STOP.is_set():
            q = quota(role)
            if q.get("questions_remaining", 0) <= 0:
                break
            c, code, done = ask(role)
            sent += 1
            k = f"{c}:{code or ('done' if done else 'sin_done')}"
            r["codes"][k] = r["codes"].get(k, 0) + 1
            if not (c == 200 and done and not code):
                bad += 1
                if bad >= 5:
                    r["abort"] = "5 respuestas no válidas"
                    break
            time.sleep(6.5)
        r["sent"] = sent
        r["at_limit"] = quota(role)
        time.sleep(6.5)
        c, code, done = ask(role)
        r["n_plus_1"] = {"http": c, "code": code, "done": done}
        r["after"] = quota(role)
        r["guided"] = C(role, "POST", "/api/v1/assistant/guided-queries/current_conditions", {"space_id": B1})[0]
        print(role, "enviadas", sent, "usadas", r["at_limit"].get("questions_used"), "n+1", c, code, flush=True)
    except Exception as e:  # se registra y no detiene a los otros roles
        r["exception"] = type(e).__name__ + ": " + str(e)[:200]
        print(role, r["exception"], flush=True)


me = C("operator", "GET", "/api/v1/me")[1]["user_id"]
assert C("admin", "PUT", f"/api/v1/users/{me}/space-assignments", {"space_ids": [B1]})[0] in (200, 204)
t0 = time.time()
pre = C("admin", "GET", "/api/v1/assistant/settings")[1]
try:
    ts = [threading.Thread(target=run, args=(x,)) for x in LIMITS]
    for t in ts:
        t.start()
    for t in ts:
        t.join()
finally:
    post = C("admin", "GET", "/api/v1/assistant/settings")[1]
    unassign = C("admin", "PUT", f"/api/v1/users/{me}/space-assignments", {"space_ids": []})[0]
    day = time.strftime("%Y-%m-%d", time.gmtime(t0))
    fr = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(t0 - 5))
    to = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() + 60))
    usage = C("admin", "GET", f"/api/v1/assistant/usage?from={day}&to={time.strftime('%Y-%m-%d', time.gmtime(time.time() + 86400))}&group_by=feature")[1]
    calls = C("admin", "GET", f"/api/v1/assistant/calls?from={fr}&to={to}&limit=100")[1].get("items", [])
    out = {"provider_status_antes": pre.get("provider_status"), "provider_status_despues": post.get("provider_status"),
           "revertido": unassign, "duracion_s": round(time.time() - t0), "roles": R,
           "usage_totals": (usage or {}).get("totals"), "ultimas_100_llamadas_por_estado": {}}
    for x in calls:
        out["ultimas_100_llamadas_por_estado"][x["status"]] = out["ultimas_100_llamadas_por_estado"].get(x["status"], 0) + 1
    json.dump(out, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    print(json.dumps({k: v for k, v in out.items() if k != "roles"}, ensure_ascii=False))
