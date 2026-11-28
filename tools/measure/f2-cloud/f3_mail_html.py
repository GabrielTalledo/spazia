"""Correo de prueba HTML (cierre de F3): el administrador solicita un reporte de b001 con el operador de prueba asignado;
criterio fijado antes: el reporte llega a ready y /email-budget cuenta un envío más sin diferidos. La recepción y el
formato HTML los confirma el tesista en su bandeja."""
import lib, json, time, sys
C = lib.call; B1 = "00000000-0000-4000-8000-00000000b001"; R = []
def chk(w, ok, det=""): R.append({"what": w, "ok": bool(ok), "det": str(det)[:250]}); print("OK  " if ok else "FALLA", w, "|", str(det)[:220])
op = C("operator", "GET", "/api/v1/me")[1]["user_id"]
budget = lambda: (C("admin", "GET", "/api/v1/email-budget")[1] or {})
try:
    chk("(prep) operador asignado a b001", C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": [B1]})[0] in (200, 204))
    b0 = budget(); chk("presupuesto antes", True, b0)
    c, j, *_ = C("admin", "POST", f"/api/v1/spaces/{B1}/reports", {"kind": "custom", "period_start": "2026-11-26", "period_end": "2026-11-27", "format": "pdf", "sections": ["summary"]})
    rid = (j or {}).get("report_id"); chk("reporte solicitado (202)", c == 202 and rid, (c, (j or {}).get("detail")))
    st = None
    for _ in range(24):
        time.sleep(5)
        items = (C("admin", "GET", f"/api/v1/spaces/{B1}/reports?limit=20")[1] or {}).get("items", [])
        st = next((x for x in items if x["report_id"] == rid), {}).get("status")
        if st in ("ready", "failed"): break
    chk("reporte ready", st == "ready", st)
    time.sleep(60)
    b1 = budget(); chk("un envío más contado, sin diferidos", b1.get("used", 0) > b0.get("used", 0) and b1.get("pending_budget_count", 0) == 0, (b0, b1))
finally:
    C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": []})
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
