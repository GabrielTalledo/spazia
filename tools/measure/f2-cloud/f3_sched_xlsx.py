"""FE-73 programado: tarea de informe xlsx de fecha fija como operador; criterio: run succeeded y aparece un reporte xlsx ready generado por la tarea (firma PK). Correo: no verificable sin sesión del destinatario."""
import lib, json, time, datetime as dt, sys
C = lib.call; S1 = "2a3be9db-f83f-49ed-90bd-64b728d9a32c"
iso = lambda d: d.strftime("%Y-%m-%dT%H:%M:%SZ"); now = dt.datetime.now(dt.timezone.utc); R = []
def chk(w, ok, det=""): R.append({"what": w, "ok": bool(ok), "det": str(det)[:250]}); print("OK  " if ok else "FALLA", w, "|", str(det)[:200])
def adm(m, p, b=None):
    r = C("admin", m, p, b); return r
op = C("operator", "GET", "/api/v1/me")[1]["user_id"]
adm("PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": [S1]})
tid = None
try:
    before = {x["report_id"] for x in (C("operator", "GET", f"/api/v1/spaces/{S1}/reports?limit=50")[1] or {}).get("items", [])}
    fut = now + dt.timedelta(seconds=75)
    c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{S1}/scheduled-tasks", {"scope": "space", "space_id": S1, "kind": "report", "run_at": iso(fut), "title": "QA F3 xlsx programado", "timezone": "America/Lima", "params": {"period": "weekly", "format": "xlsx", "sections": ["summary", "environment"]}, "enabled": True})
    tid = (j or {}).get("scheduled_task_id"); chk("tarea de informe xlsx de fecha fija creada (201)", c == 201 and tid, c)
    time.sleep(75 + 80)
    c, j, *_ = C("operator", "GET", f"/api/v1/scheduled-tasks/{tid}/runs"); runs = (j or {}).get("items", [])
    chk("ejecución succeeded", any(r["status"] == "succeeded" for r in runs), [(r["status"], r.get("error")) for r in runs][:3])
    time.sleep(15)
    items = (C("operator", "GET", f"/api/v1/spaces/{S1}/reports?limit=50")[1] or {}).get("items", [])
    new = [x for x in items if x["report_id"] not in before]
    chk("la tarea generó un reporte nuevo en formato xlsx con estado ready", any(x.get("format") == "xlsx" and x["status"] == "ready" for x in new), [(x.get("format"), x["status"]) for x in new])
    for x in new:
        if x.get("format") == "xlsx" and x["status"] == "ready":
            c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{S1}/reports/{x['report_id']}/download"); import urllib.request
            b = urllib.request.urlopen(j["url"] if j["url"].startswith("http") else lib.BASE + j["url"], timeout=60).read() if c == 200 else b""
            chk("descarga xlsx programado con firma PK", b[:2] == b"PK", (c, len(b))); break
finally:
    if tid: C("operator", "PATCH", f"/api/v1/spaces/{S1}/scheduled-tasks/{tid}", {"scope": "space", "space_id": S1, "kind": "report", "run_at": iso(now + dt.timedelta(days=60)), "title": "QA F3 xlsx programado", "timezone": "America/Lima", "params": {"period": "weekly", "format": "xlsx", "sections": ["summary"]}, "enabled": False})
    adm("PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": []})
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
