"""LOTE-F5-08 · cierre: retira de la vista los datos de arnés y deja datos presentables para las capturas de la compuerta.

Uso (F5_DIR propio, fuera del repositorio): python -X utf8 presentable.py inventory | archive | apply
- inventory: lista los espacios y los nodos no retirados; no cambia nada.
- archive: archiva los espacios que no son de este guion, da de baja sus nodos emulados y marca como leídas las
  notificaciones de las cuentas de prueba (los datos se conservan; el estado previo queda en la instantánea final de la ventana
  anterior). Los nodos no emulados no se tocan.
- apply: crea dos espacios con eventos, tareas, activos, incidencias y encuestas de nombres presentables, y tres nodos
  emulados; escribe en `context.json` las claves que lee `e2e_f5.mjs figs`.
"""
import json
import sys

import seed
from common import call, ctx, fresh, sql

PARK, COURT = "Parque Los Álamos", "Losa Santa Rosa"
OWN = {PARK, COURT}


def ok(r, what):
    return seed.ok(r, what)


def items(path):
    out, cursor = [], None
    while True:
        j = ok(call("admin", "GET", f"{path}?limit=100" + (f"&cursor={cursor}" if cursor else "")), path)
        out += j.get("items", [])
        cursor = j.get("next_cursor")
        if not cursor:
            return out


def inventory():
    fresh(force=True)
    spaces, nodes = items("/spaces"), [n for n in items("/nodes") if n.get("status") != "retired"]
    names = {s["space_id"]: s["name"] for s in spaces}
    for s in spaces:
        print("espacio", s["status"], s["space_id"][:8], s["name"])
    for n in nodes:
        print("nodo", n.get("status"), "emulado" if n.get("is_emulated") else "físico", n["node_id"][:8], n.get("name"),
              "·", names.get(n.get("space_id"), "sin espacio"))
    return spaces, nodes


def archive():
    spaces, nodes = inventory()
    keep = {s["space_id"] for s in spaces if s["name"] in OWN and s["status"] == "active"}
    for n in nodes:
        if n.get("space_id") in keep:
            continue
        if not n.get("is_emulated"):
            print("se conserva (no emulado)", n["node_id"][:8], n.get("name"))
            continue
        r = call("admin", "POST", f"/nodes/{n['node_id']}/decommission", {"reason": "Retiro de un nodo emulado"})
        print("baja", n["node_id"][:8], r[0])
    old = [s["space_id"] for s in spaces if s["space_id"] not in keep and s["status"] != "archived"]
    for sid in old:
        sql(f"UPDATE space SET status='archived', public_data_enabled=false WHERE space_id='{sid}';")
    print("espacios archivados", len(old))
    for role in ("user", "operator", "admin"):
        r = call(role, "POST", "/me/notifications/read-all", {})
        print("notificaciones leídas", role, r[0])


def apply():
    import datetime as dt
    from common import LIMA
    fresh(force=True)
    today = dt.datetime.now(LIMA).date()

    def day(n):
        return (today + dt.timedelta(days=n)).isoformat()

    def when(n, hour):
        return f"{day(n)}T{hour:02d}:00:00-05:00"

    c = ctx()
    spaces = c.get("spaces", {})
    existing = {s["name"]: s["space_id"] for s in items("/spaces") if s["status"] == "active"}
    for key, name, kind, capacity in (("fleet1", PARK, "park", 60), ("booking", COURT, "slab", 24)):
        spaces[key] = existing.get(name) or ok(call("admin", "POST", "/spaces", {
            "name": name, "kind": kind, "capacity": capacity, "timezone": "America/Lima", "status": "active",
            "public_data_enabled": True, "opening_hours": seed.OPEN}), name)["space_id"]
    spaces["fleet2"] = spaces["history"] = spaces["fleet1"]
    park, court = spaces["fleet1"], spaces["booking"]
    me = ok(call("operator", "GET", "/me"), "operator")
    ok(call("admin", "PUT", f"/users/{me['user_id']}/space-assignments", {"space_ids": [park, court]}), "asignación")
    ctx(spaces=spaces, operator_spaces_before=c.get("operator_spaces_before", me.get("space_ids") or []))
    ok(call("operator", "PUT", f"/spaces/{court}/booking-policy", seed.POLICY), "política")

    for space, n, hour, title, text in (
            (court, 1, 9, "Taller de vóley", "Práctica abierta para principiantes."),
            (court, 3, 17, "Torneo del barrio", "Partidos por equipos de la zona."),
            (court, 8, 10, "Clase de baile", "Sesión al aire libre."),
            (park, 2, 8, "Caminata saludable", "Recorrido guiado por el parque."),
            (park, 5, 16, "Feria de reciclaje", "Puntos de acopio y charlas breves.")):
        ok(call("operator", "POST", f"/spaces/{space}/events", {
            "starts_at": when(n, hour), "ends_at": when(n, hour + 2), "title": title, "description": text,
            "is_public": True, "capacity": 30, "registration_open": True}), title)

    assets = {}
    for name, kind, serial, place in (("Luminaria del acceso norte", "lighting", "LUM-014", "Acceso norte"),
                                      ("Banca de madera", "furniture", "BAN-003", "Zona de descanso"),
                                      ("Bebedero central", "water", "BEB-001", "Junto a la pérgola"),
                                      ("Panel de normas", "signage", "SEN-002", "Entrada principal"),
                                      ("Juego de redes", "sports_equipment", "DEP-007", "Depósito")):
        assets[name] = ok(call("operator", "POST", f"/spaces/{park}/assets", {
            "name": name, "kind": kind, "serial": serial, "installed_on": day(-120), "location_note": place}), name)["asset_id"]

    for title, status, priority, extra in (
            ("Revisar la malla perimétrica", "todo", "medium", {"checks": ["Revisar los anclajes", "Tensar la malla"]}),
            ("Cambiar la luminaria del acceso norte", "todo", "high", {"asset_id": assets["Luminaria del acceso norte"]}),
            ("Pintar las bancas", "in_progress", "low", {"asset_id": assets["Banca de madera"]}),
            ("Limpiar el bebedero", "in_progress", "medium", {"asset_id": assets["Bebedero central"]}),
            ("Podar los arbustos del ingreso", "done", "low", {})):
        ok(call("operator", "POST", f"/spaces/{park}/work-items",
                {"title": title, "status": status, "priority": priority, "due_on": day(5), **extra}), title)

    for category, text in (("cleanliness", "Hay un tacho lleno junto a la entrada principal."),
                           ("infrastructure", "Una baldosa suelta cerca de la pérgola."),
                           ("equipment", "La luz del acceso norte no enciende por la noche.")):
        ok(call("user", "POST", f"/spaces/{park}/incidents", {"category": category, "description": text}), category)

    for title, prompt, options, publish in (
            ("Horarios preferidos", "¿Cuándo prefieres venir al parque?", ["Por la mañana", "Por la tarde"], True),
            ("Sombra y descanso", "¿Qué mejorarías primero?", ["Más sombra", "Más bancas", "Más bebederos"], False)):
        survey = ok(call("operator", "POST", f"/spaces/{park}/surveys", {
            "title": title, "questions": [{"kind": "single_choice", "prompt": prompt, "options": options}]}), title)
        if publish:
            ok(call("operator", "POST", f"/spaces/{park}/surveys/{survey['survey_id']}/publish", {}), "publicar")

    seed.SPACES.update({"p1": PARK, "p2": COURT})
    seed.NODES.update({"n1": "p1", "n2": "p2"})
    nodes = ctx().get("nodes", {})
    for key in ("n1", "n2"):
        if key not in nodes:
            nodes[key] = seed.node(key, park if key == "n1" else court)
            ctx(nodes=nodes)
    print(json.dumps({"spaces": spaces, "nodes": nodes}, indent=1))


if __name__ == "__main__":
    {"inventory": inventory, "archive": archive, "apply": apply}[sys.argv[1]]()
