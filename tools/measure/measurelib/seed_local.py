"""Siembra LOCAL para la corrida en seco: N espacios públicos con su nodo emulado y sesiones `user` y `admin`.

Solo para la base de la Compose local (usa `docker exec` en el contenedor SPAZIA_DB_CONTAINER). No toca `prod`: en la
nube los nodos y las sesiones los provee el orquestador. Escribe un archivo de entorno (por defecto en el directorio
temporal) con las variables que leen los arneses; no imprime cookies.
Uso: python tools/measure/measurelib/seed_local.py --nodes 7 --env-file RUTA
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import os
import secrets
import subprocess
import uuid
from pathlib import Path


def psql(sql: str) -> None:
    c = os.environ.get("SPAZIA_DB_CONTAINER")
    if not c:
        raise SystemExit("error: SPAZIA_DB_CONTAINER debe nombrar el contenedor de la base local (corrida en seco)")
    r = subprocess.run(["docker", "exec", "-i", "-e", f"PGPASSWORD={os.environ.get('SPAZIA_DB_PASSWORD', '')}", c, "psql", "-U",
                        os.environ.get("SPAZIA_DB_USER", "spazia"), "-d", os.environ.get("SPAZIA_DB_NAME", "spazia"), "-X", "-q",
                        "-v", "ON_ERROR_STOP=1", "-f", "-"], input=sql, text=True, capture_output=True)
    if r.returncode:
        raise SystemExit("error de SQL: " + r.stderr.strip()[:300])


def session(role: str, spaces: list[str], mfa: bool) -> tuple[str, str]:
    uid, token = str(uuid.uuid4()), base64.urlsafe_b64encode(secrets.token_bytes(32)).decode().rstrip("=")
    h = hashlib.sha256(token.encode()).hexdigest()
    assigns = "".join(f"INSERT INTO space_assignment (app_user_id,space_id,created_at) VALUES ('{uid}','{s}',now());" for s in spaces)
    psql(f"""INSERT INTO app_user (app_user_id,issuer,subject,email,display_name,avatar_color,role,status,created_at,updated_at)
 VALUES ('{uid}','measure','{uid}','measure-{uid[:8]}@example.invalid','Medicion','#336699','{role}','active',now(),now());
{assigns}
INSERT INTO user_session (token_hash,app_user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at,mfa_verified,ip_trunc,user_agent)
 VALUES (decode('{h}','hex'),'{uid}',now(),now(),now() + interval '8 hours',now() + interval '12 hours',{str(mfa).lower()},'127.0.0.0','measure');""")
    return uid, f"__Host-session={token}"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--nodes", type=int, default=7)
    ap.add_argument("--env-file", type=Path, required=True)
    a = ap.parse_args()
    sites = []
    for i in range(a.nodes):
        sid, nid = str(uuid.uuid4()), str(uuid.uuid4())
        vars_ = "".join(f"INSERT INTO space_variable (space_id,variable_id,enabled,thresholds,created_at) SELECT '{sid}', variable_id, true, '{{}}', now() FROM variable_catalog WHERE code='{c}';"
                        for c in ("temperature", "relative_humidity", "uv_index"))
        hours = '{"mon":[["00:00","24:00"]],"tue":[["00:00","24:00"]],"wed":[["00:00","24:00"]],"thu":[["00:00","24:00"]],"fri":[["00:00","24:00"]],"sat":[["00:00","24:00"]],"sun":[["00:00","24:00"]]}'
        psql(f"""INSERT INTO space (space_id,name,slug,kind,capacity,timezone,opening_hours,color,boundary_version,occupancy_low,occupancy_high,occupancy_hysteresis,public_data_enabled,status,created_at,updated_at)
 VALUES ('{sid}','Medicion {i + 1}','med-{sid[:8]}','court',10,'America/Lima','{hours}','#336699',0,0.40,0.80,0.05,true,'active',now(),now());
{vars_}
INSERT INTO node (node_id,thing_name,hardware_model,has_camera,is_emulated,status,agent_version,config_version,created_at,updated_at)
 VALUES ('{nid}','{nid}','emulator',false,true,'active','0.0.0',1,now(),now());
INSERT INTO node_assignment (node_assignment_id,node_id,space_id,valid,created_at) VALUES ('{uuid.uuid4()}','{nid}','{sid}',tstzrange(now() - interval '30 days', NULL),now());""")
        sites.append((nid, sid))
    _, user_cookie = session("user", [], False)
    _, admin_cookie = session("admin", [], True)
    nodes = ",".join(f"{n}:{n}:{s}" for n, s in sites)
    a.env_file.write_text(f'export SPAZIA_PV01_NODES="{nodes}"\nexport SPAZIA_USER_COOKIE="{user_cookie}"\nexport SPAZIA_ADMIN_COOKIE="{admin_cookie}"\n', encoding="utf-8")
    print(f"sembrados {len(sites)} espacios con nodo emulado y 2 sesiones locales; entorno en {a.env_file}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
