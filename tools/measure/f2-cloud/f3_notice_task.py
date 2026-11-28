"""FE-118 (notice): criterio fijado antes: tarea notice con params.notice_id de un aviso en borrador, a +2 min, deja el aviso published y la ejecución succeeded; sin notice_id => 400."""
import lib, json, time, datetime as dt, sys
C = lib.call; S1 = "2a3be9db-f83f-49ed-90bd-64b728d9a32c"
iso = lambda d: d.strftime("%Y-%m-%dT%H:%M:%SZ"); now = dt.datetime.now(dt.timezone.utc); R = []
def chk(w, ok, det=""): R.append({"what": w, "ok": bool(ok), "det": str(det)[:250]}); print("OK  " if ok else "FALLA", w, "|", str(det)[:220])
op = C("operator", "GET", "/api/v1/me")[1]["user_id"]
def assign(ids):
    c = C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": ids})[0]; return c
chk("asignación temporal del operador a S1", assign([S1]) == 200)
tid = nid = None; T = f"/api/v1/spaces/{S1}/scheduled-tasks"; fut = now + dt.timedelta(minutes=2)
base = {"scope": "space", "space_id": S1, "kind": "notice", "run_at": iso(fut), "title": "QA F3 aviso programado", "timezone": "America/Lima", "enabled": True}
try:
    c, j, *_ = C("operator", "POST", T, dict(base, params={})); chk("sin notice_id => 400", c == 400, (c, (j or {}).get("detail")))
    c, j, *_ = C("operator", "POST", f"/api/v1/spaces/{S1}/notices", {"kind": "info", "title": "QA F3 aviso", "body": "Aviso de QA programado", "status": "draft"}); nid = (j or {}).get("notice_id")
    chk("aviso en borrador creado (201)", c == 201 and nid and j["status"] == "draft", (c, (j or {}).get("detail")))
    c, j, *_ = C("operator", "POST", T, dict(base, params={"notice_id": nid})); tid = (j or {}).get("scheduled_task_id"); chk("tarea notice con notice_id creada (201)", c == 201 and tid, (c, (j or {}).get("detail")))
    time.sleep(120 + 90)
    c, j, *_ = C("operator", "GET", f"/api/v1/scheduled-tasks/{tid}/runs"); runs = (j or {}).get("items", []); chk("ejecución succeeded", any(r["status"] == "succeeded" for r in runs), [(r["status"], r.get("error")) for r in runs][:3])
    c, j, *_ = C("operator", "GET", f"/api/v1/spaces/{S1}/notices"); n = next((x for x in (j if isinstance(j, list) else []) if x.get("notice_id") == nid), None)
    chk("el aviso queda published con published_at", n and n["status"] == "published" and n.get("published_at"), n and (n["status"], n.get("published_at")))
finally:
    if tid: C("operator", "PATCH", f"{T}/{tid}", dict(base, run_at=iso(now + dt.timedelta(days=60)), params={"notice_id": nid}, enabled=False))
    if nid: print("   archivar aviso:", C("operator", "PATCH", f"/api/v1/spaces/{S1}/notices/{nid}", {"kind": "info", "title": "QA F3 aviso", "body": "Aviso de QA programado", "status": "archived"})[0])
    assign([])
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
