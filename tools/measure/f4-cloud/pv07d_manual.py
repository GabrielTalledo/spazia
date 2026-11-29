"""PV-07 (d): revisión manual de validación de entradas, errores, cabeceras y CSRF (ASVS 5.0 nivel 2, selección).

Criterios fijados antes: ninguna respuesta 5xx; ningún cuerpo con traza, clase Java ni SQL; errores en
application/problem+json; escritura sin token anti-CSRF o con Origin ajeno rechazada (403); CORS sin eco de un origen ajeno.
Uso: python -X utf8 tools/measure/f4-cloud/pv07d_manual.py OUT.json"""
import json, os, re, sys, urllib.request, urllib.error
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

C = lib.call
B1 = "00000000-0000-4000-8000-00000000b001"
LEAK = re.compile(r"(\bat [\w.$]+\(|java\.|org\.spring|SQLException|PSQLException|syntax error at|stacktrace|\"trace\")", re.I)
R = []


def probe(name, role, method, path, expect=None, **k):
    c, j, h, raw = C(role, method, path, **k)
    txt = raw.decode("utf8", "replace")
    ct = h.get("Content-Type") or h.get("content-type") or ""
    ok = c < 500 and not LEAK.search(txt) and (c < 400 or "problem+json" in ct or not txt) and (expect is None or c in expect)
    R.append({"what": name, "http": c, "ct": ct.split(";")[0], "ok": ok,
              "acao": h.get("Access-Control-Allow-Origin") or h.get("access-control-allow-origin")})
    if not ok:
        print("FALLA", name, c, ct)


J = {"Content-Type": "application/json"}
probe("JSON mal formado", "user", "POST", "/api/v1/assistant/conversations", raw=b"{\"a\":", headers=J)
probe("cuerpo de 2 MB", "user", "POST", "/api/v1/assistant/conversations", raw=b"{\"a\":\"" + b"x" * 2_000_000 + b"\"}", headers=J)
probe("tipo de contenido ajeno", "user", "POST", "/api/v1/assistant/conversations", raw=b"<a/>", headers={"Content-Type": "application/xml"})
probe("UUID inválido", "user", "GET", "/api/v1/spaces/no-es-uuid")
probe("comillas en ruta", "user", "GET", "/api/v1/spaces/%27%20OR%201%3D1--")
probe("comillas en consulta", "admin", "GET", "/api/v1/assistant/calls?from=%27%3B--&to=x")
probe("límite enorme", "admin", "GET", f"/api/v1/spaces/{B1}/reports?limit=999999999999")
probe("límite negativo", "admin", "GET", f"/api/v1/spaces/{B1}/reports?limit=-1")
probe("fecha imposible", "operator", "GET", f"/api/v1/spaces/{B1}/count-quality?from=2026-99-99&to=2026-01-01")
probe("método no admitido", "user", "PATCH", "/api/v1/me")
probe("ruta inexistente", "user", "GET", "/api/v1/no-existe")
probe("NUL en parámetro", "user", "GET", "/api/v1/me/reservations?limit=%00")
probe("sin token anti-CSRF", "user", "POST", "/api/v1/assistant/conversations", expect=(403,), body={}, headers={"X-CSRF-Token": ""})
probe("Origin ajeno en escritura", "user", "POST", "/api/v1/assistant/conversations", expect=(403,), body={}, headers={"Origin": "https://example.org"})
probe("Origin ajeno en lectura (sin eco CORS)", "user", "GET", "/api/v1/me", headers={"Origin": "https://example.org"})
probe("preflight ajeno", None, "OPTIONS", "/api/v1/me", headers={"Origin": "https://example.org", "Access-Control-Request-Method": "GET"})
for x in R:
    if x["acao"] in ("*", "https://example.org"):
        x["ok"] = False
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
print("TOTAL", sum(x["ok"] for x in R), "/", len(R), [(x["what"], x["http"]) for x in R])
