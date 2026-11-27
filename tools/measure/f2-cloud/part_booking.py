"""Reservas (FE-01, 02, 03, 08, 09, 22) y CP-07 contra prod."""
import datetime as dt
import concurrent.futures as cf
from e2e_api import chk, C, ctx


def fe_booking():
    sid = ctx["sid"]; S = f"/api/v1/spaces/{sid}"
    pol = {"slot_minutes": 60, "min_minutes": 60, "max_minutes": 120, "max_advance_days": 14, "max_active_per_user": 2,
           "cancel_deadline_minutes": 60, "no_show_release_minutes": 15, "waitlist_enabled": False, "max_per_day_per_user": 1}
    c, *_ = C("user", "PUT", S + "/booking-policy", pol); chk("FE-08", "user no edita la política (403)", c == 403, c)
    c, j, *_ = C("operator", "PUT", S + "/booking-policy", pol); chk("FE-08", "operador asignado guarda la política", c == 200, (c, j and j.get("detail")))
    c, j, *_ = C("admin", "PUT", S + "/booking-policy", dict(pol, min_minutes=180, max_minutes=60)); chk("FE-08", "servidor rechaza política incoherente (min>max)", c in (400, 422), c)
    c, j, *_ = C("admin", "PUT", S + "/booking-policy", dict(pol, slot_minutes=0)); chk("FE-08", "servidor rechaza slot_minutes=0", c in (400, 422), c)
    c, j, *_ = C("user", "GET", S + "/booking-policy"); chk("FE-08", "user lee la política", c == 200 and j["max_active_per_user"] == 2, c)
    day = (dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=2)).strftime("%Y-%m-%d")
    c, j, *_ = C("user", "GET", S + f"/availability?date={day}"); chk("FE-01", "disponibilidad por franja del día", c == 200 and len(j["slots"]) >= 20, (c, len(j["slots"]) if j else 0))
    st = {s_["status"] for s_ in j["slots"]}
    chk("FE-01", "franjas con estado y condición esperada (campo presente)", all("expected_condition" in s_ for s_ in j["slots"]), st)
    free = [s_ for s_ in j["slots"] if s_["status"] == "free"]; chk("FE-01", "hay franjas libres", len(free) > 5, st)

    def res(role, i, pz=2):
        s_ = free[i]
        return C(role, "POST", S + "/reservations", {"starts_at": s_["starts_at"], "ends_at": s_["ends_at"], "party_size": pz})

    def slot_status(start):
        j_ = C("user", "GET", S + f"/availability?date={day}")[1]
        return [x for x in j_["slots"] if x["starts_at"] == start][0]["status"]

    c, r1, *_ = res("user", 10); chk("FE-02", "usuario reserva una franja", c in (200, 201) and r1.get("reservation_id"), (c, r1 and r1.get("detail")))
    rid = r1["reservation_id"]
    c, j, *_ = res("operator", 10); chk("FE-02", "misma franja: rechazada 409 (INV-04)", c == 409, (c, j and j.get("title")))
    c, j, *_ = res("user", 12, 2); chk("FE-02", "política: 2.ª reserva el mismo día rechazada (max_per_day=1)", c in (409, 422, 400), (c, j and j.get("title")))
    c, j, *_ = res("admin", 11, 999); chk("FE-02", "cupo: grupo mayor a la capacidad rechazado", c in (400, 409, 422), (c, j and j.get("title")))
    c, j, *_ = C("user", "POST", S + "/reservations", {"starts_at": "2020-01-01T10:00:00Z", "ends_at": "2020-01-01T11:00:00Z", "party_size": 1}); chk("FE-02", "reserva en el pasado rechazada", c in (400, 409, 422), (c, j and j.get("title")))
    c, j, *_ = C("user", "GET", "/api/v1/me/reservations"); chk("FE-02", "«Mis reservas» lista la reserva", c == 200 and any(x.get("reservation_id") == rid for x in j["items"]), c)
    chk("FE-01", "franja reservada aparece no libre", slot_status(free[10]["starts_at"]) != "free", "")
    c, j, *_ = C("operator", "POST", S + f"/reservations/{rid}/cancel"); chk("FE-03", "cancelación (operador asignado)", c in (200, 204), (c, j and j.get("detail")))
    chk("FE-03", "la franja vuelve a estar libre al instante", slot_status(free[10]["starts_at"]) == "free", "")
    c, j, *_ = C("user", "POST", S + f"/reservations/{rid}/cancel"); chk("FE-03", "cancelar de nuevo no rompe (200/404/409)", c in (200, 404, 409), c)
    # CP-07
    tgt = free[18]

    def one(i):
        role = ("user", "operator", "admin")[i % 3]
        return C(role, "POST", S + "/reservations", {"starts_at": tgt["starts_at"], "ends_at": tgt["ends_at"], "party_size": 1})[0]
    with cf.ThreadPoolExecutor(20) as ex:
        codes = list(ex.map(one, range(20)))
    okn = sum(1 for x in codes if x in (200, 201)); ctx["cp07"] = codes
    chk("CP-07", f"20 simultáneas a una franja: 1 aceptada (códigos {sorted(set(codes))}, aceptadas {okn})", okn == 1, codes)
    for r_ in ("user", "operator", "admin"):
        for x in (C(r_, "GET", "/api/v1/me/reservations")[1] or {}).get("items", []):
            if x.get("space_id") == sid and x.get("status") not in ("cancelled", "released", "expired"):
                C(r_, "POST", S + f"/reservations/{x['reservation_id']}/cancel")
    # FE-09
    c, j, *_ = res("user", 14); rid2 = j.get("reservation_id") if c in (200, 201) else None; chk("FE-09", "reserva previa al cierre", rid2 is not None, (c, j and j.get("title")))
    tg = free[14]
    cl = {"starts_at": tg["starts_at"], "ends_at": tg["ends_at"], "reason": "administrative", "description": "Cierre de prueba QA", "notify_affected": True}
    c, j, *_ = C("user", "POST", S + "/closures", cl); chk("FE-09", "user no crea cierres (403)", c == 403, c)
    c, j, *_ = C("operator", "POST", S + "/closures", cl); chk("FE-09", "operador crea cierre con afectados", c in (200, 201) and (j or {}).get("affected_reservations", 0) >= 1, (c, j and {k: j.get(k) for k in ("affected_reservations", "detail")}))
    cid = (j or {}).get("closure_id")
    c, j, *_ = C("user", "GET", "/api/v1/me/notifications"); n1 = (j or {}).get("items", [])
    chk("FE-09", "el afectado recibe aviso (>=1 notificación)", c == 200 and len(n1) >= 1, (c, len(n1)))
    ctx["notif"] = [(x.get("kind") or x.get("type"), x.get("title") or x.get("message")) for x in n1][:3]
    chk("FE-09", "franja cerrada no libre", slot_status(tg["starts_at"]) != "free", "")
    c, j, *_ = C("user", "GET", "/api/v1/me/reservations"); st_ = [x for x in j["items"] if x.get("reservation_id") == rid2]
    chk("FE-09", "reserva afectada ya no confirmada", bool(st_) and st_[0].get("status") not in ("confirmed", "active", "booked"), st_ and st_[0].get("status"))
    c, j, *_ = res("user", 14); chk("FE-09", "reservar sobre cierre rechazado", c in (409, 422), c)
    if cid:
        C("operator", "DELETE", S + f"/closures/{cid}")
    tm = free[16]
    c, j, *_ = C("operator", "POST", S + "/closures", {"starts_at": tm["starts_at"], "ends_at": tm["ends_at"], "reason": "maintenance", "description": "Mantenimiento QA", "notify_affected": False}); chk("FE-22", "operador programa mantenimiento", c in (200, 201), (c, j and j.get("detail")))
    cm = (j or {}).get("closure_id")
    chk("FE-22", "mantenimiento bloquea la franja en el calendario", slot_status(tm["starts_at"]) != "free", "")
    c, j, *_ = res("user", 16); chk("FE-22", "no se puede reservar en mantenimiento", c in (409, 422), c)
    c, j, *_ = C("user", "GET", S + "/closures"); chk("FE-22", "usuario lee cierres (calendario)", c == 200, c)
    if cm:
        c, *_ = C("operator", "DELETE", S + f"/closures/{cm}"); chk("FE-22", "retirar mantenimiento libera la franja", c in (200, 204) and slot_status(tm["starts_at"]) == "free", c)
    c, *_ = C("operator", "POST", "/api/v1/spaces/00000000-0000-4000-8000-00000000b001/closures", cl); chk("PV-07", "operador no crea cierres en espacio ajeno", c in (403, 404), c)
