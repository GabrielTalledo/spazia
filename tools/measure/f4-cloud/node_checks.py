"""Comprobaciones en prod con un nodo emulado en línea: FE-66, FE-67, FE-69, FE-103 y CP-22.

Uso: python -X utf8 tools/measure/f4-cloud/node_checks.py zones|view|campaign|close|sweep DIR_TEMPORAL SALIDA.json
Requiere `node_emu.py onboard` y el agente corriendo. Nunca imprime sesiones ni guarda imágenes (solo tamaño y huella).
"""
import json, struct, sys, time
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f2-cloud"))
import lib  # noqa: E402

step, W, OUT = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
M = json.loads((W / "meta.json").read_text())
SID, NID = M["space_id"], M["node_id"]
SP = f"/api/v1/spaces/{SID}"
R = []


def chk(ident, what, ok, det=""):
    R.append({"id": ident, "what": what, "ok": bool(ok), "det": str(det)[:260], "at": datetime.now(timezone.utc).isoformat()[:19]})
    print(("OK " if ok else "NO ") + f"{ident} {what} :: {str(det)[:170]}")


def call(role, method, path, body=None):
    return lib.call(role, method, path, body)


def jpeg_size(b):
    i = 2
    while i < len(b) - 9:
        if b[i] != 0xFF:
            i += 1
            continue
        m = b[i + 1]
        if m in (0xC0, 0xC1, 0xC2):
            h, w = struct.unpack(">HH", b[i + 5:i + 9])
            return w, h
        i += 2 + struct.unpack(">H", b[i + 2:i + 4])[0]
    return None


def config():
    c, j, *_ = call("admin", "GET", f"/api/v1/nodes/{NID}/config")
    return c, j or {}


def put_config(vision, role="admin"):
    _, cur = config()
    desired = dict(cur.get("desired") or {})
    desired["version"] = int(desired.get("version", 0)) + 1
    desired["vision"] = vision
    return call(role, "PUT", f"/api/v1/nodes/{NID}/config", desired)


def wait_sync(limit=90):
    t0 = time.time()
    while time.time() - t0 < limit:
        _, cur = config()
        if cur.get("in_sync"):
            return round(time.time() - t0, 1), cur
        time.sleep(5)
    return None, config()[1]


def snapshot(role, purpose, reason):
    return lib.call(role, "POST", f"{SP}/nodes/{NID}/snapshots", {"purpose": purpose, "reason": reason})


def zones_body(name, o=0):
    return {"node_id": NID, "image_width_px": 320,
            "zones": [{"name": name, "polygon_px": [[10 + o, 10 + o], [200 + o, 10 + o], [200 + o, 150 + o], [10 + o, 150 + o]], "active": True}]}


try:
    if step == "zones":
        c, n, *_ = call("admin", "GET", f"/api/v1/nodes/{NID}")
        chk("PRE", "nodo en línea tras el alta", n.get("online"), {k: n.get(k) for k in ("status", "online", "agent_version", "has_camera")})
        c, j, *_ = call("admin", "GET", f"/api/v1/node-onboardings/{M['onboarding_id']}")
        chk("PRE", "alta guiada terminada con la primera publicación", j.get("status") == "completed" or j.get("first_published_at"), {k: j.get(k) for k in ("status", "step", "first_published_at")})
        # El núcleo exige conteo activo antes de publicar zonas: primero se activa el bloque vision (zones_version 1).
        c, j, *_ = call("admin", "POST", f"{SP}/zones", zones_body("gradas"))
        chk("FE-66", "sin conteo activo no se publican zonas (409)", c == 409, c)
        _, cur = config()
        vision = (cur.get("desired") or {}).get("vision") or {}
        first = {"enabled": True, "every_s": 10, "model": vision.get("model") or "yolo11n@1.0.0", "zones_version": 1}
        c, j, *_ = put_config(first)
        chk("FE-67", "activación del conteo aceptada (202)", c == 202, (c, (j or {}).get("code"), json.dumps((j or {}).get("errors"), ensure_ascii=False)[:150]))
        secs, cur = wait_sync()
        rep = cur.get("reported") or {}
        chk("FE-67", "el nodo informa conteo operativo", rep.get("vision_operational"), {"s": secs, "in_sync": cur.get("in_sync"), "reported_keys": sorted(rep)})
        c, j, *_ = call("operator", "POST", f"{SP}/zones", zones_body("gradas"))
        chk("FE-66", "operator no define zonas (403)", c == 403, c)
        c1, j1, *_ = call("admin", "POST", f"{SP}/zones", zones_body("gradas"))
        c2, j2, *_ = call("admin", "POST", f"{SP}/zones", zones_body("gradas", 5))
        chk("FE-66", "admin publica dos versiones de zonas (201)", c1 == 201 and c2 == 201, (c1, c2, json.dumps((j1 or {}).get("errors"), ensure_ascii=False)[:120]))
        c, j, *_ = call("admin", "GET", f"{SP}/zones/versions")
        items = j.get("items", j) if isinstance(j, dict) else j
        nums = sorted({x.get("version") or x.get("zones_version") for x in items})
        chk("FE-66", "versiones consecutivas y anteriores conservadas", len(nums) >= 2 and nums[-1] == nums[-2] + 1, nums)
        time.sleep(10)
        _, cur = config()
        vision = (cur.get("desired") or {}).get("vision") or {}
        chk("FE-66", "configuración del nodo recibe la zones_version publicada", bool(nums) and vision.get("zones_version") == nums[-1], vision)
        base = {"enabled": True, "every_s": 10, "model": vision.get("model") or "yolo11n@1.0.0", "zones_version": vision.get("zones_version") or 1}
        c, j, *_ = put_config(base | {"every_s": 1})
        chk("FE-67", "vision.every_s=1 rechazado (422) con puntero", c == 422 and "every_s" in json.dumps(j), (c, json.dumps(j.get("errors") or j.get("code"), ensure_ascii=False)[:150]))
        c, j, *_ = put_config(base | {"min_confidence": 0.99})
        chk("FE-67", "vision.min_confidence=0.99 fuera de rango (422)", c == 422, (c, (j or {}).get("code")))
        c, j, *_ = put_config(base, role="operator")
        chk("FE-67", "operator no escribe la configuración por la ruta global (403)", c == 403, c)
        c, j, *_ = put_config(base)
        chk("FE-67", "parámetros válidos aceptados (202)", c == 202, (c, (j or {}).get("code"), json.dumps((j or {}).get("errors"), ensure_ascii=False)[:150]))
        secs, cur = wait_sync()
        rep = cur.get("reported") or {}
        chk("FE-67", "el nodo informa la configuración aplicada (in_sync)", secs is not None, {"s": secs, "vision_operational": rep.get("vision_operational"), "schema_ref": bool(rep.get("agent_params_schema_ref"))})
    elif step == "view":
        c, n, *_ = call("admin", "GET", f"/api/v1/nodes/{NID}")
        _, cur = config()
        chk("PRE", "conteo operativo informado", (cur.get("reported") or {}).get("vision_operational"), {"online": n.get("online")})
        c = snapshot("user", "view", "maintenance")[0]
        chk("FE-103", "user no pide vista (403/404)", c in (403, 404), c)
        c = snapshot("operator", "view", "verify_occupancy")[0]
        chk("FE-103", "operator no asignado al espacio (403)", c == 403, c)
        c = snapshot("operator", "config", "zone_setup")[0]
        chk("FE-66", "imagen de configuración negada a operator (403)", c == 403, c)
        for ident, purpose, reason in (("FE-103", "view", "verify_occupancy"), ("FE-66", "config", "zone_setup")):
            t0 = time.time()
            c, j, h, body = snapshot("admin", purpose, reason)
            h = {k.lower(): v for k, v in h.items()}
            dims = jpeg_size(body) if c == 200 else None
            chk(ident, f"imagen {purpose}: 200 JPEG <=100 KB, ancho <=320, no-store",
                c == 200 and body[:3] == b"\xff\xd8\xff" and len(body) <= 102400 and dims and dims[0] <= 320 and "no-store" in h.get("cache-control", ""),
                {"http": c, "bytes": len(body), "dims": dims, "type": h.get("content-type"), "cache": h.get("cache-control"), "s": round(time.time() - t0, 2), "code": (j or {}).get("code") if isinstance(j, dict) else None})
            del body
        codes, retry = [], None
        for _ in range(7):
            c, j, h, _b = snapshot("admin", "view", "maintenance")
            codes.append(c)
            if c == 429:
                retry = {k.lower(): v for k, v in h.items()}.get("retry-after")
                break
        c, q, *_ = call("admin", "GET", f"{SP}/snapshots/quota")
        chk("FE-103", "séptima vista de la hora 429 con Retry-After", codes[-1] == 429 and codes.count(200) == 5 and retry, {"codes": codes, "previas_view": 1, "retry_after": retry, "quota": q})
        _, cur = config()
        vision = (cur.get("desired") or {}).get("vision") or {}
        c, j, *_ = put_config(vision | {"enabled": False})
        wait_sync()
        c2, j2, *_ = snapshot("admin", "config", "zone_setup")
        chk("FE-103", "conteo deshabilitado: 409 sin imagen", c == 202 and c2 == 409, (c, c2, (j2 or {}).get("code") if isinstance(j2, dict) else None))
        put_config(vision | {"enabled": True})
        secs, _ = wait_sync()
        chk("FE-67", "conteo reactivado y sincronizado", secs is not None, secs)
        c, j, *_ = call("admin", "GET", "/api/v1/audit-entries?limit=50")
        items = [x for x in ((j or {}).get("items") or []) if NID in json.dumps(x) and "snapshot" in x.get("action", "")]
        chk("CP-22", "las vistas quedan auditadas sin la imagen", c == 200 and items and "/9j/" not in json.dumps(items), {"http": c, "n": len(items), "ej": json.dumps(items[:1], ensure_ascii=False)[:170]})
    elif step == "campaign":
        base = datetime.now(timezone.utc).replace(microsecond=0) + timedelta(seconds=45)
        sessions = [{"starts_at": (base + timedelta(seconds=90 * i)).strftime("%Y-%m-%dT%H:%M:%SZ"), "duration_s": 60} for i in range(3)]
        body = {"node_id": NID, "name": "QA F4 campaña", "sessions": sessions, "every_s": 10}
        c = call("operator", "POST", f"{SP}/validation-campaigns", body)[0]
        chk("FE-69", "operator no crea campañas (403)", c == 403, c)
        c, j, *_ = call("admin", "POST", f"{SP}/validation-campaigns", body)
        chk("FE-69", "admin crea campaña de 3 sesiones (201)", c == 201, (c, (j or {}).get("code")))
        (W / "campaign.json").write_text(json.dumps({"id": (j or {}).get("campaign_id"), "last_end": (base + timedelta(seconds=240)).isoformat()}))
    elif step == "close":
        info = json.loads((W / "campaign.json").read_text())
        path = f"{SP}/validation-campaigns/{info['id']}"
        c, j, *_ = call("admin", "GET", path)
        ses = j.get("sessions", [])
        chk("FE-69", "cada sesión recibió del nodo conteos automáticos", len(ses) == 3 and all(s.get("auto_mean") is not None for s in ses), [(s.get("state"), s.get("auto_mean")) for s in ses])
        zone = "gradas"
        for s in ses[:2]:
            c, r, *_ = call("admin", "PUT", f"{path}/sessions/{s['session_id']}/manual-count", {"counts": {zone: 3}})
            chk("FE-69", "conteo manual registrado", c == 200, (c, (r or {}).get("code"), json.dumps((r or {}).get("errors"), ensure_ascii=False)[:120]))
        c, j, *_ = call("admin", "GET", path)
        summary = {k: v for k, v in j.items() if k != "sessions"}
        chk("FE-69", "campaña informa cobertura 2/3 y error de 2 sesiones", "0.66" in json.dumps(summary) or '"sessions_with_manual": 2' in json.dumps(summary), json.dumps(summary, ensure_ascii=False)[:260])
        chk("FE-69", "ninguna respuesta de campaña lleva imagen", "/9j/" not in json.dumps(j) and "data:image" not in json.dumps(j))
        fr = datetime.now(timezone.utc).strftime("%Y-%m-%d")
        c, q, *_ = call("admin", "GET", f"{SP}/count-quality?from={fr}&to={fr}")
        chk("FE-69", "calidad del conteo del espacio consultable (200)", c == 200, (c, json.dumps(q, ensure_ascii=False)[:170]))
        c, o, *_ = call("admin", "GET", f"{SP}/series?variable=occupancy&granularity=minute&from={fr}T00:00:00Z&to={fr}T23:59:59Z")
        chk("FE-67", "serie de ocupación del espacio responde", c == 200, (c, json.dumps(o, ensure_ascii=False)[:170]))
finally:
    prev = json.loads(OUT.read_text(encoding="utf8")) if OUT.exists() else []
    OUT.write_text(json.dumps(prev + R, ensure_ascii=False, indent=1), encoding="utf8")
    print(f"{step}: {sum(r['ok'] for r in R)}/{len(R)}")
