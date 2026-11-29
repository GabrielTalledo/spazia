"""PV-07 (c): límites de tasa. Criterios fijados antes (04 PV-07 (c)): ráfagas a la API, al ingreso y al asistente hasta
obtener 429; X-Forwarded-For falsificado no altera el límite; 50 usuarios legítimos simultáneos tras una misma IP no reciben 429.
 C1 asistente: > 10 preguntas/min de un usuario → 429 rate_limited (usuario con la cuota agotada: costo 0).
 C2 igual con XFF distinto en cada petición → mismo límite.
 C3 API autenticada: ráfaga de 300 GET → algún 429.   C4 ingreso: ráfaga de 150 inicios → algún 429.
 C5 50 peticiones simultáneas de sesiones legítimas desde la misma IP → 0 respuestas 429. Aquí solo hay 3 cuentas de prueba:
    se registra como aproximación, no como «50 usuarios».
Uso: python -X utf8 tools/measure/f4-cloud/pv07c_bursts.py OUT.json"""
import json, os, sys, time, collections
from concurrent.futures import ThreadPoolExecutor
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

C = lib.call
B1 = "00000000-0000-4000-8000-00000000b001"
R = {}


def count(xs):
    return dict(collections.Counter(str(x) for x in xs))


for r in ("user", "operator", "admin"):
    lib.token(r)
R["C5"] = count(ThreadPoolExecutor(50).map(lambda i: C(("user", "operator", "admin")[i % 3], "GET", "/api/v1/me")[0], range(50)))
print("C5", R["C5"], flush=True)
cid = C("user", "POST", "/api/v1/assistant/conversations", {})[1]["conversation_id"]
R["cuota_user_antes"] = C("user", "GET", "/api/v1/assistant/quota")[1].get("questions_remaining")


def ask(i, spoof):
    h = {"Accept": "text/event-stream"}
    if spoof:
        h["X-Forwarded-For"] = f"203.0.113.{i}"
    c, j, *_ = C("user", "POST", f"/api/v1/assistant/conversations/{cid}/messages", {"content": "¿Hay alertas?", "space_id": B1}, headers=h)
    return f"{c}:{(j or {}).get('code') if isinstance(j, dict) else None}"


try:
    if R["cuota_user_antes"] == 0:
        for name, spoof in (("C1", False), ("C2", True)):
            time.sleep(65)
            seq = [ask(i, spoof) for i in range(16)]
            R[name] = {"secuencia": seq, "primer_429": next((i + 1 for i, s in enumerate(seq) if s.startswith("429:rate_limited")), None)}
            print(name, R[name]["primer_429"], count(seq), flush=True)
    else:
        R["C1"] = "omitido: el user aún tiene cuota"
finally:
    C("user", "DELETE", f"/api/v1/assistant/conversations/{cid}")
R["C3"] = count(ThreadPoolExecutor(30).map(lambda i: C("user", "GET", "/api/v1/me")[0], range(300)))
print("C3", R["C3"], flush=True)
disc = C(None, "GET", "/api/v1/auth/login")[0]
paths = ["/api/v1/auth/login", "/oauth2/authorization/google", "/auth/login"]
codes = {p: C(None, "GET", p)[0] for p in paths}
start = next((p for p, c in codes.items() if c in (302, 303)), paths[0])
R["ingreso_ruta"] = {"probadas": codes, "usada": start}
R["C4"] = count(ThreadPoolExecutor(20).map(lambda i: C(None, "GET", start)[0], range(150)))
print("ingreso", codes, "C4", R["C4"], flush=True)
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
