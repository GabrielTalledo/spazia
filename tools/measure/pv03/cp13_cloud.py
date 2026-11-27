"""CP-13 en la nube con 2 replicas: tareas programadas de un solo disparo (kind recalc, global) deben tener exactamente 1 ejecucion cada una. Salida resumida."""
import sys, os, json, time, datetime as dt
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud")); import lib
ids = [sys.argv[1]] if len(sys.argv) > 1 else []
for i in range(2 if ids else 3):
    run = (dt.datetime.now(dt.timezone.utc) + dt.timedelta(seconds=60 + 45 * i)).strftime("%Y-%m-%dT%H:%M:%SZ")
    c, j, *_ = lib.call("admin", "POST", "/api/v1/scheduled-tasks", {"scope": "global", "kind": "recalc", "title": f"QA CP-13 {i}", "timezone": "America/Lima", "params": {}, "enabled": True, "run_at": run}); ids.append(j["scheduled_task_id"])
time.sleep(240)
out = []
for t in ids:
    c, j, *_ = lib.call("admin", "GET", f"/api/v1/scheduled-tasks/{t}/runs?limit=20"); items = (j or {}).get("items", j if isinstance(j, list) else [])
    out.append({"task": t[:8], "status": c, "runs": len(items), "states": [x.get("status", x.get("state")) for x in items]})
print(json.dumps(out)); print("CUMPLE" if all(o["runs"] == 1 for o in out) else "NO CUMPLE")
