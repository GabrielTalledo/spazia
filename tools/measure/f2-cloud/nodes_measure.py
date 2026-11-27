"""Muestrea /current, /space-conditions, recomendaciones y alertas de los 3 espacios con nodos vivos; crea una regla bajo el valor observado (CP-05/INV-11)."""
import json, sys, time
import lib
SP = {"s1": "fe74084c-408a-4da2-a2c3-654dfd359641", "s2": "8cf18755-205d-4625-936f-f56aa27ed1f6", "s3": "46984b45-457a-40eb-a827-ae5fcd532eda"}
N = int(sys.argv[1]); out = []; rule = None
for i in range(N):
    row = {"t": time.strftime("%H:%M:%SZ", time.gmtime())}
    for k, s in SP.items():
        c, j, *_ = lib.call("user", "GET", f"/api/v1/spaces/{s}/current"); row[k] = j
    c, j, *_ = lib.call("user", "GET", f"/api/v1/space-conditions"); row["cond"] = j
    c, j, *_ = lib.call("user", "GET", f"/api/v1/spaces/{SP['s1']}/recommendations"); row["rec"] = j
    if rule is None:
        v = {x["code"]: x for x in (row["s1"] or {}).get("variables", [])}
        if "temperature" in v and v["temperature"].get("value") is not None:
            thr = round(v["temperature"]["value"] - 1.0, 1)
            c, j, *_ = lib.call("operator", "POST", f"/api/v1/spaces/{SP['s1']}/alert-rules", {"source": "variable", "variable": "temperature", "operator": "above", "threshold_high": thr, "hold_seconds": 60, "hysteresis": 1, "severity": "medium", "enabled": True})
            rule = {"created_at": row["t"], "threshold": thr, "status": c, "id": (j or {}).get("alert_rule_id")}; row["rule"] = rule
    c, j, *_ = lib.call("operator", "GET", f"/api/v1/spaces/{SP['s1']}/alerts"); row["alerts"] = j
    out.append(row); json.dump(out, open(sys.argv[2], "w")); time.sleep(60)
