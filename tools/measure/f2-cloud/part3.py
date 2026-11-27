"""QA nube F2 parte 2: foto con admin (CP-21, FE-105), reglas/alertas con operador asignado (FE-43/44). Sin reverificar TOTP."""
import json, os, sys, urllib.request, urllib.error
import lib, e2e_api as E, part_more as P
from e2e_api import chk, C, ctx

def main():
    for r in ("user", "operator", "admin"):
        c = C(r, "GET", "/api/v1/me")[0]
        if c != 200: print("SESION_MUERTA", r, c); sys.exit(2)
    E.fe_space()
    sid = ctx["sid"]; S = f"/api/v1/spaces/{sid}"
    print("SID", sid)
    png = P._png(); body = {"content_type": "image/png", "size_bytes": len(png), "alt_text": "Vista de la losa en la prueba"}
    c, *_ = C("user", "POST", S + "/photo-uploads", body); chk("CP-21", "user no sube fotos (403)", c == 403, c)
    c, *_ = C("admin", "POST", S + "/photo-uploads", dict(body, content_type="image/gif")); chk("CP-21", "tipo gif rechazado", c in (400, 422), c)
    c, *_ = C("admin", "POST", S + "/photo-uploads", dict(body, size_bytes=50_000_000)); chk("CP-21", "50 MB rechazado", c in (400, 413, 422), c)
    c, j, *_ = C("admin", "POST", S + "/photo-uploads", body); chk("CP-21", "admin obtiene URL de subida", c == 201, (c, j and list(j)))
    if c == 201:
        pid = j["space_photo_id"]; req = urllib.request.Request(j["upload_url"], data=png, method="PUT", headers=j["upload_headers"])
        try: pc = urllib.request.urlopen(req, timeout=30).status
        except urllib.error.HTTPError as e: pc = e.code
        chk("CP-21", "PUT a la URL prefirmada", pc in (200, 204), pc)
        c, j2, *_ = C("admin", "POST", S + f"/photos/{pid}/confirm"); chk("FE-105", "confirmar foto (202 processing)", c == 202, (c, j2 and j2.get("status")))
        import time; items = []
        for _ in range(10):
            time.sleep(2); c, j3, *_ = C("user", "GET", S + "/photos"); items = j3 if isinstance(j3, list) else []
            if items and items[0].get("status") == "ready": break
        chk("FE-105", "galería del usuario con foto lista", c == 200 and items and items[0].get("status") == "ready", (c, [i.get("status") for i in items]))
        if items:
            it = items[0]; print("CLAVES", list(it))
            for k in ("thumbnail_url", "medium_url", "url", "thumb_url"):
                u = it.get(k)
                if not u: continue
                chk("FE-105", f"{k} firmada por la CDN", "Signature=" in u and "Key-Pair-Id=" in u, u.split("?")[0][-30:])
                try:
                    r = urllib.request.urlopen(u, timeout=30); d = r.read(); chk("FE-105", f"{k} se descarga", r.status == 200 and len(d) > 0, (r.status, r.headers.get("content-type"), len(d)))
                    chk("CP-21", f"{k} sin metadatos (QA-metadata ausente)", b"QA-metadata" not in d, len(d))
                except urllib.error.HTTPError as e: chk("FE-105", f"{k} se descarga", False, e.code)
                b = u.split("?")[0]
                try: bc = urllib.request.urlopen(b, timeout=30).status; ct = ""
                except urllib.error.HTTPError as e: bc = e.code
                chk("PV-07(f)", f"{k} sin firma rechazada", bc in (401, 403), bc)
        ctx["pid"] = pid
        c, *_ = C("operator", "DELETE", S + f"/photos/{pid}"); chk("FE-105", "operador asignado quita la foto (204)", c == 204, c)
    # FE-43 / FE-44
    rule = {"source": "variable", "variable": "temperature", "operator": "above", "threshold_high": 30, "hold_seconds": 60, "hysteresis": 1, "severity": "medium", "enabled": True}
    c, *_ = C("user", "POST", S + "/alert-rules", rule); chk("FE-43", "user no crea reglas (403)", c == 403, c)
    c, j, *_ = C("operator", "POST", S + "/alert-rules", rule); chk("FE-43", "operador crea regla", c in (200, 201), (c, j and j.get("detail")))
    arid = (j or {}).get("alert_rule_id")
    c, *_ = C("operator", "POST", S + "/alert-rules", dict(rule, hold_seconds=-5)); chk("FE-43", "regla inválida rechazada", c in (400, 422), c)
    if arid:
        c, *_ = C("operator", "PATCH", S + f"/alert-rules/{arid}", {"enabled": False}); chk("FE-43", "desactivar regla", c == 200, c)
        c, j, *_ = C("user", "GET", S + "/alert-rules"); chk("FE-43", "user no lee reglas", c in (403, 404), c)
    c, j, *_ = C("operator", "GET", S + "/alerts"); chk("FE-44", "lista de alertas", c == 200, c)
    c, *_ = C("operator", "POST", S + "/alerts/00000000-0000-4000-8000-000000000999/ack"); chk("FE-44", "ack inexistente 404", c == 404, c)
    json.dump(E.R, open(os.path.join(os.environ["TEMP"], "part3.json"), "w"), ensure_ascii=False, indent=1)
    print("RESUMEN", sum(1 for r in E.R if r[2]), "/", len(E.R))
main()
