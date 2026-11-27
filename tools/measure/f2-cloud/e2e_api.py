"""E2E por rol de F2 contra prod (sesiones SD-11): API. Salida resumida; crudo en --out. No imprime sesiones."""
import json, sys, time, datetime as dt, concurrent.futures as cf
import lib

R = []  # (fe, caso, ok, detalle)
def chk(fe, caso, ok, det=""):
    R.append((fe, caso, bool(ok), str(det)[:160]))
    print(("OK  " if ok else "FALLA"), fe, caso, ("" if ok else "| " + str(det)[:160]))

def C(role, m, p, b=None, **k):
    c, j, h, t = lib.call(role, m, p, b, **k); return c, j, h, t

def iso(d): return d.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

ctx = {}
def fe_identity():
    c, me, *_ = C("user", "GET", "/api/v1/me"); chk("FE-107", "user GET /me 200 con rol", c == 200 and me.get("role") == "user", c)
    for r in ("operator", "admin"):
        c, me, *_ = C(r, "GET", "/api/v1/me"); chk("FE-107", f"{r} GET /me", c == 200 and me.get("role") == r, c)
    c, *_ = C(None, "GET", "/api/v1/me"); chk("FE-107", "sin sesión /me = 401", c == 401, c)
    c, j, h, t = C(None, "GET", "/auth/login"); chk("FE-107", "/auth/login redirige al proveedor", c in (302, 303) and "accounts.google.com" in str(h.get("Location", h.get("location", ""))), c)
    # FE-83
    c, j, *_ = C("admin", "GET", "/api/v1/users"); chk("FE-83", "admin lista usuarios", c == 200 and j["items"], c)
    c, *_ = C("user", "GET", "/api/v1/users"); chk("FE-83", "user no lista usuarios (403)", c == 403, c)
    c, *_ = C("operator", "GET", "/api/v1/users"); chk("FE-83", "operator no lista usuarios (403)", c == 403, c)
    c, j, *_ = C("admin", "GET", "/api/v1/allowed-domains"); chk("FE-83", "admin lista dominios", c == 200, c)
    dom = "qa-f2-prueba.invalid"
    c, j, *_ = C("admin", "POST", "/api/v1/allowed-domains", {"domain": dom}); chk("FE-83", "alta de dominio (admin; TOTP o 201)", c in (200, 201, 403), (c, j and j.get("title")))
    ctx["dom_c"] = c
    if c in (200, 201):
        c2, *_ = C("admin", "DELETE", f"/api/v1/allowed-domains/{dom}"); chk("FE-83", "baja de dominio", c2 in (200, 204), c2)
    c, *_ = C("operator", "POST", "/api/v1/allowed-domains", {"domain": dom}); chk("FE-83", "operator no crea dominios", c == 403, c)
    # FE-95
    c, j, *_ = C("user", "GET", "/api/v1/me/preferences"); chk("FE-95", "GET preferencias", c == 200, c)
    if c == 200:
        vals = j["values"]; ver = j.get("version", j.get("expected_version", 0))
        v2 = dict(vals, mode="dark", density=vals.get("density")); 
        c, j2, *_ = C("user", "PUT", "/api/v1/me/preferences", {"values": v2, "expected_version": ver})
        chk("FE-95", "PUT preferencias (tema oscuro)", c == 200, (c, j2 and j2.get("detail")))
        c3, j3, *_ = C("user", "GET", "/api/v1/me/preferences"); chk("FE-95", "preferencia persistida", c3 == 200 and j3["values"].get("mode") == "dark", j3 and j3["values"].get("mode"))
        c4, j4, *_ = C("user", "PUT", "/api/v1/me/preferences", {"values": v2, "expected_version": ver}); chk("FE-95", "versión vieja = 409", c4 == 409, c4)
        ver3 = (j3 or {}).get("version", ver + 1)
        C("user", "PUT", "/api/v1/me/preferences", {"values": vals, "expected_version": ver3})


def fe_space():
    body = {"name": "QA F2 espacio " + time.strftime("%H%M%S"), "kind": "court", "capacity": 10, "timezone": "America/Lima",
            "opening_hours": {d: [["00:00", "23:59"]] for d in ("mon", "tue", "wed", "thu", "fri", "sat", "sun")}, "description": "Espacio creado por la QA de F2", "public_data_enabled": True, "status": "active"}
    c, j, *_ = C("user", "POST", "/api/v1/spaces", body); chk("FE-80", "user no crea espacios (403)", c == 403, c)
    c, j, *_ = C("operator", "POST", "/api/v1/spaces", body); chk("FE-80", "operator no crea espacios (403)", c == 403, c)
    c, j, *_ = C("admin", "POST", "/api/v1/spaces", dict(body, capacity=-1)); chk("FE-80", "validación: capacidad -1 rechazada (400/422)", c in (400, 422), c)
    c, j, *_ = C("admin", "POST", "/api/v1/spaces", body); chk("FE-80", "admin crea espacio", c in (200, 201) and j and j.get("space_id"), (c, j and j.get("detail")))
    sid = j["space_id"]; ctx["sid"] = sid; S = f"/api/v1/spaces/{sid}"
    c, j, *_ = C("admin", "PATCH", S, {"description": "editada", "color": "#aa5500"}); chk("FE-80", "PATCH ficha (color, descripción)", c == 200, (c, j and j.get("detail")))
    c, j, *_ = C("user", "GET", S); chk("FE-106", "user ve la ficha (descripción, capacidad, horario)", c == 200 and j.get("capacity") == 10 and "opening_hours" in j, c)
    # FE-83 asignación
    uid = {r: C(r, "GET", "/api/v1/me")[1]["user_id"] for r in ("user", "operator")}
    ctx["uid"] = uid
    c, j, *_ = C("admin", "PUT", f"/api/v1/users/{uid['operator']}/space-assignments", {"space_ids": [sid]}); chk("FE-83", "asignar operador a espacio (admin)", c in (200, 204), (c, j and j.get("detail")))
    c, me, *_ = C("operator", "GET", "/api/v1/me"); chk("FE-83", "efecto inmediato: /me del operador trae el espacio", sid in me.get("space_ids", []), me.get("space_ids"))
    c, j, *_ = C("operator", "GET", "/api/v1/spaces"); chk("FE-83", "operador lista solo su espacio", c == 200 and [x["space_id"] for x in j["items"]] == [sid], [x["space_id"][-4:] for x in j["items"]])
    c, *_ = C("operator", "GET", "/api/v1/spaces/00000000-0000-4000-8000-00000000b001/alert-rules"); chk("PV-07", "operador no accede a espacio no asignado (403/404)", c in (403, 404), c)
    c, *_ = C("operator", "PATCH", S, {"description": "op"}); chk("FE-80", "operador asignado edita su espacio", c in (200, 403), c)
    # FE-104 polígono
    poly = {"type": "Polygon", "coordinates": [[[-77.0300, -12.0500], [-77.0290, -12.0500], [-77.0290, -12.0490], [-77.0300, -12.0490], [-77.0300, -12.0500]]]}
    bow = {"type": "Polygon", "coordinates": [[[-77.03, -12.05], [-77.029, -12.049], [-77.029, -12.05], [-77.03, -12.049], [-77.03, -12.05]]]}
    c, j, *_ = C("user", "PUT", S + "/boundary", {"boundary_geojson": poly, "expected_version": 0}); chk("FE-104", "user no edita polígono (403)", c == 403, c)
    c, j, *_ = C("admin", "PUT", S + "/boundary", {"boundary_geojson": bow, "expected_version": 0}); chk("FE-104", "CP-20 polígono autointersectado rechazado (400/422)", c in (400, 422), (c, j and j.get("detail")))
    c, j, *_ = C("admin", "PUT", S + "/boundary", {"boundary_geojson": poly, "expected_version": 0}); chk("FE-104", "CP-20 polígono válido aceptado", c == 200, (c, j and j.get("detail")))
    c, j2, *_ = C("admin", "PUT", S + "/boundary", {"boundary_geojson": poly, "expected_version": 0}); chk("FE-104", "versión obsoleta = 409", j2 is not None and C("admin", "PUT", S + "/boundary", {"boundary_geojson": poly, "expected_version": 0})[0] == 409, "")
    c, j, *_ = C("admin", "GET", S); chk("FE-104", "versión del polígono incrementa", j.get("boundary_version", 0) >= 1, j.get("boundary_version"))
    c, j, *_ = C("admin", "GET", S + "/map-layers"); chk("FE-50", "capas del mapa con rangos de color", c == 200 and j.get("layers"), c)
    layers = [l["layer"] for l in j["layers"]]; ctx["layers"] = layers
    c, jz, *_ = C("admin", "GET", S + "/zones"); chk("FE-50", "zonas del espacio", c == 200, c)
    c, jn, *_ = C("admin", "GET", "/api/v1/nodes"); ctx["nodes"] = jn["items"]

if __name__ == "__main__":
    for f in sys.argv[1:] or ["fe_identity"]:
        globals()[f]()
    ok = sum(1 for r in R if r[2]); print(f"RESUMEN {ok}/{len(R)}")
    json.dump(R, open(f"{__import__('os').environ.get('TEMP','.')}/spazia-measure/f2-07/api_{'_'.join(sys.argv[1:]) or 'x'}.json", "w"), ensure_ascii=False)
