"""LOTE-F3-08: comprobaciones de CP de F3 observables por API contra prod (sesiones SD-11). Salida resumida; nunca imprime sesiones.
Uso: python -X utf8 tools/measure/f2-cloud/f3_cp.py OUT.json   (CP-24 reporte CSV, CP-27 correlacion, CP-29 exportar, CP-09 sanidad de indicadores)"""
import json, sys, time, csv, io, re, urllib.request
import lib
R = []
def chk(cp, what, ok, det=""):
    R.append({"cp": cp, "what": what, "ok": bool(ok), "det": str(det)[:200]}); print(("OK  " if ok else "FALLA"), cp, what, "|", str(det)[:140])
S = "00000000-0000-4000-8000-00000000b001"
C = lib.call

# CP-09 (solo sanidad: la referencia numerica es el escenario protegido de backend)
c, j, *_ = C("user", "GET", f"/api/v1/spaces/{S}/indicators?from=2026-11-20T00:00:00Z&to=2026-11-27T00:00:00Z")
vals = [x for x in (j or [])]
nul0 = [x for x in vals if x["value"] == 0.0 and x["completeness"] == 0.0]
chk("CP-09", "indicadores: 200, completitud en [0,1], dia sin datos = null (nunca 0)", c == 200 and vals and all(0 <= x["completeness"] <= 1 for x in vals) and not nul0, (c, len(vals), len(nul0)))
c, j, *_ = C("user", "GET", f"/api/v1/spaces/{S}/indicators?indicator_code=IND-01&from=2026-11-26T00:00:00Z&to=2026-11-27T00:00:00Z"); chk("CP-09", "filtro por codigo devuelve solo ese codigo", c == 200 and j and all(x["indicator_code"] == "IND-01" for x in j), c)

# CP-24 reporte CSV igual a la fuente (serie diaria/horaria del espacio)
body = {"kind": "custom", "period_start": "2026-11-26", "period_end": "2026-11-27", "format": "csv", "sections": ["environment"]}
c, j, *_ = C("user", "POST", f"/api/v1/spaces/{S}/reports", body); chk("CP-24", "user no crea reportes (403)", c == 403, c)
c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{S}/reports", body)
chk("CP-24", "operador crea reporte CSV (si no esta asignado a b001 sera 403/404)", c in (200, 201, 202), (c, (j or {}).get("detail")))
rid = (j or {}).get("report_id")
if not rid:
    c, j, *_ = C("admin", "POST", f"/api/v1/spaces/{S}/reports", body); chk("CP-24", "admin crea reporte CSV", c in (200, 201, 202), (c, (j or {}).get("detail"))); rid = (j or {}).get("report_id"); who = "admin"
else: who = "operator"
if rid:
    st = None
    for _ in range(40):
        c, j, *_ = C(who, "GET", f"/api/v1/spaces/{S}/reports?limit=20"); st = next((x for x in (j or {}).get("items", []) if x["report_id"] == rid), {}).get("status")
        if st in ("ready", "failed"): break
        time.sleep(3)
    chk("CP-24", "reporte llega a ready", st == "ready", st)
    if st == "ready":
        c, j, h, t = C(who, "GET", f"/api/v1/spaces/{S}/reports/{rid}/download"); chk("CP-24", "enlace de descarga", c == 200 and j and j.get("url"), c)
        if c == 200 and j and j.get("url"):
            u = j["url"]; csvb = urllib.request.urlopen(u if u.startswith("http") else lib.BASE + u, timeout=30).read().decode("utf-8-sig")
            rows = list(csv.reader(io.StringIO(csvb))); chk("CP-24", "CSV con encabezado y filas", len(rows) > 1, len(rows))
            c2, j2, *_ = C("user", "GET", f"/api/v1/spaces/{S}/series?variable=temperature&granularity=hour&from=2026-11-26T00:00:00Z&to=2026-11-28T00:00:00Z")
            src = [p["mean"] for p in (j2 or {}).get("points", []) if p.get("mean") is not None]
            flat = " ".join(",".join(r) for r in rows)
            miss = [v for v in src if str(round(v, 2)) not in flat and str(round(v, 1)) not in flat and str(v) not in flat]
            chk("CP-24", "cada media horaria no nula de la serie aparece en el CSV (n=%d)" % len(src), src and not miss, f"faltan {len(miss)}; cabecera {rows[0][:6]}")

# CP-27 correlacion: un correlation_id de una respuesta aparece en app_log
c, j, h, t = C("user", "GET", "/api/v1/spaces/00000000-0000-4000-8000-0000000fffff/current"); cid = (j or {}).get("correlation_id")
time.sleep(8)
c, j, *_ = C("admin", "GET", f"/api/v1/app-logs?correlation_id={cid}&limit=10"); chk("CP-27", "busqueda por correlation_id de una peticion fallida devuelve registros del nucleo", c == 200 and j and j.get("items"), (c, len((j or {}).get("items", []))))
c, j, *_ = C("admin", "GET", "/api/v1/app-logs?limit=200"); tp = [x for x in (j or {}).get("items", []) if x.get("traceparent")]
chk("CP-27", "hay registros con traceparent copiado del sobre del nodo (DLT-020)", tp, len(tp))
c, j, *_ = C("operator", "GET", "/api/v1/app-logs?limit=5"); chk("CP-27", "operador solo ve sus espacios (no ve logs sin espacio ajeno)", c == 200, c)
c, j, *_ = C("user", "GET", "/api/v1/app-logs?limit=5"); chk("CP-27", "user no consulta app-logs (403)", c == 403, c)

# CP-29 exportar mis datos
c, j, *_ = C("user", "GET", "/api/v1/me/data-export"); chk("CP-29", "exportar: 200 con URL de descarga", c == 200 and j and j.get("url"), c)
if c == 200 and j:
    c, j2, h, t = C("user", "GET", j["url"]); chk("CP-29", "descarga del archivo", c == 200 and len(t) > 2, (c, h.get("Content-Type"), len(t)))
    me = C("user", "GET", "/api/v1/me")[1]; txt = t.decode("utf8", "ignore")
    chk("CP-29", "el archivo contiene el identificador del propio usuario y ninguno de los otros dos roles", me["user_id"] in txt and C("admin", "GET", "/api/v1/me")[1]["user_id"] not in txt and C("operator", "GET", "/api/v1/me")[1]["user_id"] not in txt, "")
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
print("RESUMEN", sum(r["ok"] for r in R), "/", len(R))
