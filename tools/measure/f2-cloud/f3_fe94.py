"""FE-94 en prod. Criterio (03 §8, contrato): PATCH /me corrige el nombre (1..80, 400 fuera de rango) y deja auditoría sin valores; GET /privacy/retention responde 200 con una fila por tipo de dato a los 3 roles; exportación incluye el nombre corregido; purga auditada operations.retention.purged visible si se dispara."""
import lib, json, sys
C = lib.call; R = []
def chk(w, ok, det=""): R.append({"what": w, "ok": bool(ok), "det": str(det)[:250]}); print("OK  " if ok else "FALLA", w, "|", str(det)[:200])
pol = {}
for r in ("user", "operator", "admin"):
    c, j, *_ = C(r, "GET", "/api/v1/privacy/retention"); pol[r] = j
    items = j if isinstance(j, list) else (j or {}).get("items", [])
    chk(f"retención visible para {r} (200, filas)", c == 200 and len(items) >= 1, (c, len(items), [x.get("data_type") or x.get("kind") for x in items][:8]))
print("   ejemplo:", json.dumps(pol["user"], ensure_ascii=False)[:300])
chk("los tres roles ven la misma política", pol["user"] == pol["operator"] == pol["admin"])
c, me, *_ = C("user", "GET", "/api/v1/me"); orig = me["display_name"]
try:
    c, j, *_ = C("user", "PATCH", "/api/v1/me", {"display_name": "QA Rectificado"}); chk("PATCH /me rectifica el nombre (200)", c == 200 and j.get("display_name") == "QA Rectificado", (c, j and j.get("display_name")))
    chk("GET /me refleja el nombre", C("user", "GET", "/api/v1/me")[1]["display_name"] == "QA Rectificado")
    c, *_ = C("user", "PATCH", "/api/v1/me", {"display_name": ""}); chk("nombre vacío => 400", c == 400, c)
    c, *_ = C("user", "PATCH", "/api/v1/me", {"display_name": "x" * 81}); chk("nombre de 81 caracteres => 400", c == 400, c)
    c, j, *_ = C("user", "GET", "/api/v1/me/data-export"); u = j["url"]; u = u[u.index("/api"):] if "/api" in u else u
    c, d, *_ = C("user", "GET", u); chk("exportación incluye el nombre rectificado", c == 200 and "QA Rectificado" in json.dumps(d, ensure_ascii=False), c)
    c, j, *_ = C("admin", "GET", "/api/v1/audit-logs?action=identity.profile.rectified&limit=5")
    if c != 200 or not (j or {}).get("items"):
        c2, j2, *_ = C("admin", "GET", "/api/v1/audit-logs?limit=100"); acts = sorted({x["action"] for x in (j2 or {}).get("items", [])})
        chk("auditoría de la rectificación visible", any("rectif" in a for a in acts), acts)
    else: chk("auditoría de la rectificación visible (sin valores)", "QA Rectificado" not in json.dumps(j) and len(j["items"]) >= 1, len(j["items"]))
finally:
    c, *_ = C("user", "PATCH", "/api/v1/me", {"display_name": orig}); chk("limpieza: nombre original repuesto", c == 200 and C("user", "GET", "/api/v1/me")[1]["display_name"] == orig, c)
c, j, *_ = C("admin", "GET", "/api/v1/audit-logs?action=operations.retention.purged&limit=5"); chk("purga auditada operations.retention.purged ya registrada", c == 200 and len((j or {}).get("items", [])) >= 1, (c, len((j or {}).get("items", []))))
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
