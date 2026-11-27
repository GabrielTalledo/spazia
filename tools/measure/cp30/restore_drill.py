"""CP-30: ensayo de restauración del último volcado lógico en un PostgreSQL desechable (FE-97, RNF-08).

Mide RTO (descarga + restauración + verificación) y RPO (antigüedad del volcado frente al fallo simulado).
Sin secretos en salida; el contenedor y el volcado local se destruyen al terminar. Salida: JSON resumido.
"""

import argparse
import hashlib
import json
import subprocess
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path

BUCKET = "tesis-spazia-prod-backups"
IMAGE = "public.ecr.aws/docker/library/postgres:18-alpine"
NAME = "spazia-cp30-restore"


def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, check=kw.pop("check", True), **kw)


def psql(sql):
    out = run(["docker", "exec", NAME, "psql", "-U", "postgres", "-d", "spazia", "-At", "-c", sql])
    return out.stdout.strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--profile", default="spazia-deploy")
    a = ap.parse_args()
    aws = ["aws", "--profile", a.profile, "--region", "us-east-1"]
    res = {"image": IMAGE}
    fail_at = datetime.now(timezone.utc)  # fallo simulado: la base se pierde ahora
    t0 = time.monotonic()
    keys = run(aws + ["s3api", "list-objects-v2", "--bucket", BUCKET, "--prefix", "daily/", "--query",
                      "sort_by(Contents,&LastModified)[-1].[Key,LastModified,Size]", "--output", "json"]).stdout
    key, modified, size = json.loads(keys)
    taken = datetime.fromisoformat(modified)
    res.update(key=key, size_bytes=size, dump_at=taken.isoformat(), failure_at=fail_at.isoformat())
    res["rpo_seconds"] = round((fail_at - taken).total_seconds())
    with tempfile.TemporaryDirectory() as td:
        dump = Path(td) / "dump"
        run(aws + ["s3", "cp", f"s3://{BUCKET}/{key}", str(dump), "--only-show-errors"])
        meta = json.loads(run(aws + ["s3api", "head-object", "--bucket", BUCKET, "--key", key]).stdout)["Metadata"]
        digest = hashlib.sha256(dump.read_bytes()).hexdigest()
        res["sha256_ok"] = digest == meta.get("sha256")
        res["t_download_s"] = round(time.monotonic() - t0, 1)
        run(["docker", "rm", "-f", NAME], check=False)
        t1 = time.monotonic()
        run(["docker", "run", "-d", "--name", NAME, "-e", "POSTGRES_PASSWORD=drill", IMAGE])
        for _ in range(60):
            if run(["docker", "exec", NAME, "pg_isready", "-U", "postgres"], check=False).returncode == 0:
                break
            time.sleep(1)
        time.sleep(3)
        res["t_container_s"] = round(time.monotonic() - t1, 1)
        run(["docker", "exec", NAME, "createdb", "-U", "postgres", "spazia"])
        run(["docker", "cp", str(dump), f"{NAME}:/tmp/dump"])
        t2 = time.monotonic()
        # Los roles de la base administrada no existen aquí: se omiten propietarios y privilegios.
        r = run(["docker", "exec", NAME, "pg_restore", "-U", "postgres", "-d", "spazia", "--no-owner", "--no-privileges",
                 "/tmp/dump"], check=False)
        res["t_restore_s"] = round(time.monotonic() - t2, 1)
        res["restore_rc"] = r.returncode
        res["restore_errors"] = [l[:160] for l in r.stderr.splitlines() if "error" in l.lower()][:8]
        t3 = time.monotonic()
        v = {}
        v["tables_public"] = int(psql("select count(*) from information_schema.tables where table_schema not in "
                                      "('pg_catalog','information_schema') and table_type='BASE TABLE'"))
        v["flyway_applied"] = psql("select count(*)||' ok='||count(*) filter (where success)||' last='||max(version) "
                                   "from flyway_schema_history") if psql(
            "select to_regclass('flyway_schema_history') is not null") == "t" else "ausente"
        v["fk_constraints"] = int(psql("select count(*) from pg_constraint where contype='f'"))
        v["fk_unvalidated"] = int(psql("select count(*) from pg_constraint where contype='f' and not convalidated"))
        rows = {}
        for t in ("space", "node", "app_user", "alert", "reading_minute", "reading_hour", "reading_day", "audit_log"):
            if psql(f"select to_regclass('{t}') is not null") == "t":
                rows[t] = int(psql(f"select count(*) from {t}"))
        v["rows"] = rows
        v["reading_orphans"] = psql(
            "select count(*) from reading_minute r left join space s on s.space_id=r.space_id where s.space_id is null"
        ) if "reading_minute" in rows and "space" in rows else "n/a"
        v["reading_range"] = psql("select min(ts)||' .. '||max(ts) from reading_minute") \
            if rows.get("reading_minute") else "vacía"
        res["verify"] = v
        res["t_verify_s"] = round(time.monotonic() - t3, 1)
    res["rto_seconds"] = round(time.monotonic() - t0)
    run(["docker", "rm", "-f", NAME], check=False)
    res["container_destroyed"] = run(["docker", "ps", "-a", "-q", "-f", f"name={NAME}"]).stdout.strip() == ""
    res["rto_ok"] = res["rto_seconds"] <= 1800
    res["rpo_ok"] = res["rpo_seconds"] <= 300
    print(json.dumps(res, indent=1, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
