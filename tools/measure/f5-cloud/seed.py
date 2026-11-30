"""LOTE-F5-08 · siembra única de la ventana (datos sintéticos declarados; nombres presentables porque salen en las FIG).

Uso: python -X utf8 seed.py apply | audience <n> | cleanup
- apply: 6 espacios (reservas, historia, 3 de flota, ráfaga), asigna al operator, da de alta 5 nodos emulados por la vía del producto
  (claves en $F5_DIR/nodes/<k>/, fuera del repositorio) y siembra 57 días de ambiente en el espacio de historia por SQL.
- audience n: deja n destinatarios (favoritos de usuarios sintéticos @example.invalid, sin correo) en el espacio de reservas.
- cleanup: desactiva los usuarios sintéticos y archiva los espacios; la baja de nodos la hace fleet_f5.py.
"""
import json
import sys

from common import F5_DIR, call, ctx, fresh, iso, sql

SPACES = {"booking": "Losa Los Olivos", "history": "Explanada Central", "fleet1": "Parque Norte",
          "fleet2": "Parque Sur", "fleet3": "Parque Este", "victim": "Parque Oeste"}
NODES = {"history": "history", "n1": "fleet1", "n2": "fleet2", "n3": "fleet3", "victim": "victim"}
OPEN = {d: [["00:00", "24:00"]] for d in ("mon", "tue", "wed", "thu", "fri", "sat", "sun")}
POLICY = {"slot_minutes": 60, "min_minutes": 60, "max_minutes": 120, "max_advance_days": 60, "max_active_per_user": 20,
          "cancel_deadline_minutes": 60, "no_show_release_minutes": 15, "waitlist_enabled": True,
          "check_in_required": False, "waitlist_offer_minutes": 30}


def ok(r, what):
    if r[0] not in (200, 201, 202, 204):
        raise SystemExit(f"{what}: {r[0]} {json.dumps(r[1], ensure_ascii=False)[:300]}")
    return r[1]


def node(key, space_id):
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.x509.oid import NameOID
    import node_emu
    w = F5_DIR / "nodes" / key
    (w / "state").mkdir(parents=True, exist_ok=True)
    k = rsa.generate_private_key(public_exponent=65537, key_size=2048)  # el SDK en Windows no carga claves EC
    key_pem = (k.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.TraditionalOpenSSL,
                                                   serialization.NoEncryption()))
    if key != "victim":
        (w / "device.key").write_bytes(key_pem)
    csr = x509.CertificateSigningRequestBuilder().subject_name(
        x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, f"f5-{key}")])).sign(k, hashes.SHA256())
    view = ok(call("admin", "POST", "/node-onboardings", {"name": f"Nodo {SPACES[NODES[key]]}", "hardware_id": f"f5-{key}-{int(__import__('time').time())}",
              "space_id": space_id, "csr_pem": csr.public_bytes(serialization.Encoding.PEM).decode()}), f"alta {key}")
    if not view.get("certificate_pem"):
        raise SystemExit(f"alta {key} sin certificado: {view.get('status')} {view.get('step')} {view.get('error_code')}")
    (w / "device.crt").write_text(view["certificate_pem"])
    nid = view["node_id"]
    # El alta guiada es la del equipo físico y no marca emulados: estos lo son y la consola debe rotularlos.
    sql(f"UPDATE node SET is_emulated=true WHERE node_id='{nid}';")
    if key == "victim":  # fleet_runner (ráfaga de CP-39) espera <id>.cert.pem y <id>.private.key en SPAZIA_NODE_CERT_DIR
        certs = F5_DIR / "certs"
        certs.mkdir(exist_ok=True)
        (certs / f"{nid}.private.key").write_bytes(key_pem)
        (certs / f"{nid}.cert.pem").write_text(view["certificate_pem"])
    endpoint = node_emu.aws("iot", "describe-endpoint", "--endpoint-type", "iot:Data-ATS", "--query", "endpointAddress", "--output", "text")
    (w / "meta.json").write_text(json.dumps({"node_id": nid, "space_id": space_id}))
    (w / "node.json").write_text(json.dumps({
        "thing_name": nid, "env": "prod", "state_dir": str(w / "state"), "cert": str(w / "device.crt"), "key": str(w / "device.key"),
        "endpoint": endpoint,
        "controllers": {x: "simulated" for x in ("environment_sensor", "display", "buzzer", "count_source")} | {"clock": "real"},
        "mount": {"sensor_head": {"location": "facade", "distance_m": 20, "floor": None},
                  "camera": {"location": "indoor", "distance_m": 20, "floor": None}, "uv_diffuser_factor": None}}))
    return nid


def history_sql(space, nid):
    # Mediana 2,0 / MAD 0,4 para IUV a cada hora diurna; ayer a las 12: IUV 9, humedad 140 y salto de temperatura (CP-25).
    val = {"uv_index": "1.6 + (i % 3) * 0.4", "temperature": "20 + (i % 3) * 0.5", "relative_humidity": "50 + (i % 3)"}
    day = "(date_trunc('day', now() AT TIME ZONE 'America/Lima') - make_interval(days => d)) AT TIME ZONE 'America/Lima'"
    out = []
    for code, expr in val.items():
        out.append(f"""INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id)
 SELECT '{space}', v.variable_id, {day} + make_interval(hours => h, mins => i), x.val, x.val, x.val, 1, '{nid}', gen_random_uuid()
   FROM variable_catalog v, generate_series(1,57) d, generate_series(6,18) h, generate_series(0,59) i,
        LATERAL (SELECT (CASE WHEN d = 1 AND h = 12 AND '{code}' = 'uv_index' THEN 9
                              WHEN d = 1 AND h = 9 AND '{code}' = 'relative_humidity' AND i = 5 THEN 140
                              ELSE {expr} END)::real AS val) x
  WHERE v.code='{code}' ON CONFLICT DO NOTHING;""")
    # El salto va a las 19:00, hora sin historial: con historial prevalece el desvío (SPEC-028 R1 y R2).
    out.append(f"""INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id)
 SELECT '{space}', v.variable_id, {day.replace('d)', '1)')} + make_interval(hours => 19, mins => i), x.val, x.val, x.val, 1, '{nid}', gen_random_uuid()
   FROM variable_catalog v, generate_series(0,14) i, LATERAL (SELECT (CASE WHEN i >= 5 THEN 28 ELSE 20 END)::real AS val) x
  WHERE v.code='temperature' ON CONFLICT DO NOTHING;""")
    out.append(f"""INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n,computed_at)
 SELECT space_id, variable_id, date_trunc('hour', ts), sum(mean), min(min), max(max), avg(mean), count(*), now()
   FROM reading_minute WHERE space_id='{space}' GROUP BY 1,2,3 ON CONFLICT DO NOTHING;""")
    out.append(f"UPDATE space SET public_data_enabled=true WHERE space_id='{space}';")
    return "\n".join(out)


def outline(space):
    """Contorno del espacio de historia: sin él no tiene coordenadas y no se consulta ningún pronóstico de IUV (FE-49)."""
    view = ok(call("admin", "GET", f"/spaces/{space}"), "espacio")
    if not view.get("boundary_geojson"):
        ring = [[-77.030, -12.050], [-77.029, -12.050], [-77.029, -12.049], [-77.030, -12.049], [-77.030, -12.050]]
        ok(call("admin", "PUT", f"/spaces/{space}/boundary", {"boundary_geojson": {"type": "Polygon", "coordinates": [ring]},
                "expected_version": view.get("boundary_version", 0)}), "contorno")


def apply():
    fresh(force=True)
    c = ctx()
    c.setdefault("spaces", {})
    for key, name in SPACES.items():
        if key not in c["spaces"]:
            c["spaces"][key] = ok(call("admin", "POST", "/spaces", {"name": name, "kind": "other", "capacity": 20, "timezone": "America/Lima",
                                   "status": "active", "public_data_enabled": False, "opening_hours": OPEN}), name)["space_id"]
            ctx(spaces=c["spaces"])
    outline(c["spaces"]["history"])
    users = {r: ok(call(r, "GET", "/me"), r) for r in ("user", "operator", "admin")}
    mine = sorted(set(users["operator"].get("space_ids") or []) | set(c["spaces"].values()))
    ok(call("admin", "PUT", f"/users/{users['operator']['user_id']}/space-assignments", {"space_ids": mine}), "asignación del operator")
    ctx(users={r: u["user_id"] for r, u in users.items()}, operator_spaces_before=users["operator"].get("space_ids") or [])
    ok(call("operator", "PUT", f"/spaces/{c['spaces']['booking']}/booking-policy", POLICY), "política")
    nodes = ctx().get("nodes", {})
    for key, space in NODES.items():
        if key not in nodes:
            nodes[key] = node(key, c["spaces"][space])
            ctx(nodes=nodes)
    sql(history_sql(c["spaces"]["history"], nodes["history"]))
    ctx(seeded_at=iso())
    print(json.dumps({"spaces": c["spaces"], "nodes": nodes, "dir": str(F5_DIR)}, indent=1))


def audience(n):
    space = ctx()["spaces"]["booking"]
    sql(f"""DELETE FROM favorite_space f USING app_user u WHERE f.app_user_id=u.app_user_id AND f.space_id='{space}' AND u.issuer='qa-f5';
INSERT INTO app_user (app_user_id,issuer,subject,email,display_name,avatar_color,role,status,created_at,updated_at)
 SELECT gen_random_uuid(),'qa-f5','a'||i,'qa-f5-'||i||'@example.invalid','Vecino '||i,'#336699','user','active',now(),now()
   FROM generate_series(1,{n}) i WHERE NOT EXISTS (SELECT 1 FROM app_user x WHERE x.issuer='qa-f5' AND x.subject='a'||i);""")
    have = preview(space)
    need = n - have
    if need > 0:
        sql(f"""INSERT INTO favorite_space (app_user_id,space_id,position,created_at)
 SELECT app_user_id,'{space}',1,now() FROM app_user WHERE issuer='qa-f5' ORDER BY subject LIMIT {need};""")
    print("audiencia", preview(space), "objetivo", n)


def preview(space):
    j = ok(call("operator", "POST", f"/spaces/{space}/notice-audience-preview", {"kind": "space_users"}), "vista previa de audiencia")
    return j["recipient_count"]


def cleanup():
    fresh(force=True)
    c = ctx()
    sql("DELETE FROM favorite_space f USING app_user u WHERE f.app_user_id=u.app_user_id AND u.issuer='qa-f5';"
        "UPDATE app_user SET status='disabled', updated_at=now() WHERE issuer='qa-f5';")
    ok(call("admin", "PUT", f"/users/{c['users']['operator']}/space-assignments", {"space_ids": c["operator_spaces_before"]}), "reponer operator")
    for key, sid in c["spaces"].items():
        sql(f"UPDATE space SET status='archived', public_data_enabled=false WHERE space_id='{sid}';")
    print("limpio; quedan archivados", len(c["spaces"]), "espacios")


if __name__ == "__main__":
    {"apply": apply, "cleanup": cleanup}.get(sys.argv[1], lambda: audience(int(sys.argv[2])))()
