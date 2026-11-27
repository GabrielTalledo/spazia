"""E2E funcional con escritura por rol contra prod (F3): tarea programada (crear y editar), reporte bajo demanda, aviso y consulta de auditoria.
Sesiones SD-11; nunca imprime sesiones. Limpieza: el contrato no ofrece DELETE de tareas, reportes ni avisos; lo creado se deja
deshabilitado/archivado y rotulado «QA F3» (ver EV). Uso: python -X utf8 f3_e2e_write.py OUT.json"""
import json, sys, time, datetime as dt
import lib
C = lib.call; R = []
def chk(what, ok, det=""):
    R.append({"what": what, "ok": bool(ok), "det": str(det)[:240]}); print(("OK  " if ok else "FALLA"), what, "|", str(det)[:160])
QA = "00000000-0000-4000-8000-00000000b002"; B1 = "00000000-0000-4000-8000-00000000b001"
op = C("operator", "GET", "/api/v1/me")[1]["user_id"]
tag = "QA F3 " + dt.datetime.now(dt.timezone.utc).strftime("%m%d%H%M")
created = {}
c, *_ = C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": [QA, B1]}); chk("(prep) admin asigna al operador a QA y b001", c in (200, 204), c)
try:
    # RBAC: user no escribe
    body_t = {"scope": "space", "space_id": QA, "kind": "report", "run_at": "2027-01-15T15:00:00Z", "title": tag, "timezone": "America/Lima", "params": {"period": "weekly", "format": "pdf", "sections": ["summary"]}, "enabled": True}
    c, *_ = C("user", "POST", f"/api/v1/spaces/{QA}/scheduled-tasks", body_t); chk("user no crea tareas (403)", c == 403, c)
    c, *_ = C("user", "POST", f"/api/v1/spaces/{B1}/reports", {"kind": "custom", "period_start": "2026-11-26", "period_end": "2026-11-27", "format": "csv"}); chk("user no solicita reportes (403)", c == 403, c)
    c, *_ = C("user", "POST", f"/api/v1/spaces/{QA}/notices", {"kind": "info", "title": tag, "body": "x", "status": "draft"}); chk("user no crea avisos (403)", c == 403, c)
    # tarea programada: crear y editar (operador)
    c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{QA}/scheduled-tasks", body_t); tid = (j or {}).get("scheduled_task_id"); chk("operador crea tarea programada (201)", c == 201 and tid, (c, (j or {}).get("detail") or (j or {}).get("title")))
    if tid:
        created["task"] = tid
        c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{QA}/scheduled-tasks"); its = (j or {}).get("items", j or []); chk("la tarea aparece en el listado con next_run_at", any(x["scheduled_task_id"] == tid and x.get("next_run_at") for x in its), c)
        body_e = dict(body_t, title=tag + " editada", params={"period": "weekly", "format": "csv", "sections": ["summary", "alerts"]}, run_at="2027-01-16T15:00:00Z")
        c, j, *_ = C("operator", "PATCH", f"/api/v1/spaces/{QA}/scheduled-tasks/{tid}", body_e); chk("operador edita la tarea (200) y el cambio se refleja", c == 200 and (j or {}).get("title") == tag + " editada" and (j or {}).get("params", {}).get("format") == "csv", (c, (j or {}).get("title")))
    # reporte bajo demanda
    c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{B1}/reports", {"kind": "custom", "period_start": "2026-11-26", "period_end": "2026-11-27", "format": "csv", "sections": ["environment"]}); rid = (j or {}).get("report_id"); chk("operador solicita reporte (202)", c == 202 and rid, c)
    if rid:
        st = None
        for _ in range(40):
            c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{B1}/reports?limit=20"); st = next((x for x in (j or {}).get("items", []) if x["report_id"] == rid), {}).get("status")
            if st in ("ready", "failed"): break
            time.sleep(3)
        chk("el reporte llega a ready", st == "ready", st)
        if st == "ready":
            c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{B1}/reports/{rid}/download"); u = (j or {}).get("url")
            import urllib.request
            body = urllib.request.urlopen(u if u.startswith("http") else lib.BASE + u, timeout=30).read() if c == 200 and u else b""
            chk("descarga del reporte: CSV no vacío", c == 200 and len(body) > 20, (c, len(body)))
    # aviso: crear borrador, publicar, ver como user, archivar
    nb = {"kind": "info", "title": tag, "body": "Aviso de prueba de F3", "status": "draft"}
    c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{QA}/notices", nb); nid = (j or {}).get("notice_id"); chk("operador crea aviso borrador (201)", c == 201 and nid, c)
    if nid:
        c, j, *_ = C("operator", "PATCH", f"/api/v1/spaces/{QA}/notices/{nid}", dict(nb, status="published", published_at=dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), expires_at=(dt.datetime.now(dt.timezone.utc) + dt.timedelta(hours=1)).strftime("%Y-%m-%dT%H:%M:%SZ"))); chk("operador publica el aviso (200)", c == 200 and (j or {}).get("status") == "published", c)
        c, j, *_ = C("operator", "PATCH", f"/api/v1/spaces/{QA}/notices/{nid}", dict(nb, status="archived")); chk("limpieza: aviso archivado (200)", c == 200 and (j or {}).get("status") == "archived", c)
    # auditoria como admin
    time.sleep(2)
    c, j, *_ = C("admin", "GET", f"/api/v1/audit-logs?actor_id={op}&limit=50"); acts = [x.get("action") for x in (j or {}).get("items", [])]
    chk("auditoria (admin, por actor operador) registra scheduled_task.created y report.requested", c == 200 and "scheduled_task.created" in acts and "report.requested" in acts, sorted(set(map(str, acts))))
    c, j, *_ = C("admin", "GET", f"/api/v1/audit-logs?action=report.requested&space_id={B1}&limit=10"); chk("auditoria filtra por accion y espacio", c == 200 and (j or {}).get("items") and all(x.get("action") == "report.requested" for x in j["items"]), (c, len((j or {}).get("items", []))))
    c, *_ = C("operator", "GET", "/api/v1/audit-logs?limit=5"); chk("operador no consulta auditoria (403)", c == 403, c)
    c, *_ = C("user", "GET", "/api/v1/audit-logs?limit=5"); chk("user no consulta auditoria (403)", c == 403, c)
finally:
    if created.get("task"):
        c, j, *_ = C("operator", "PATCH", f"/api/v1/spaces/{QA}/scheduled-tasks/{created['task']}", dict(body_t, title=tag + " editada", run_at="2027-01-16T15:00:00Z", enabled=False)); chk("limpieza: tarea deshabilitada (200, enabled=false)", c == 200 and (j or {}).get("enabled") is False, c)
    c, *_ = C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": []}); chk("limpieza: asignaciones del operador revertidas", c in (200, 204), c)
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
print("RESUMEN", sum(r["ok"] for r in R), "/", len(R))
