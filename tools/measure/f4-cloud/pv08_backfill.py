"""Espacio de evaluación de PV-08: reposición histórica de lecturas (≥ 28 días) por la cadena de ingesta del núcleo.

Las lecturas las genera el emulador sin cambios (`python -m spazia_node.emulator --backfill DIAS`, sumidero de archivo)
con un escenario por día (normal, ola de calor, nublado) para que los periodos comparados no sean idénticos. El arnés las
reagrupa en mensajes `readings` v1 con `reason = backfill` de hasta `--batch` minutos (el contrato admite 1440 y 128 KB),
valida cada mensaje con `contracts/schemas/readings.v1.schema.json` y los entrega a la cola de ingesta con el cuerpo de la
regla de IoT (`rule_body`), igual que el sumidero `local-queue` del emulador, a ≤ `--rate` mensajes por segundo (por
debajo del tope de 5 por nodo de RateGuard). No toca cuotas, ajustes ni nombres; solo escribe filas de lectura.

Uso:
  python -X utf8 pv08_backfill.py plan  --node-id N --from AAAA-MM-DDTHH:MM:00Z --until ... --manifest M.json
  python -X utf8 pv08_backfill.py send  --node-id N --from ... --until ... --manifest M.json --queue-name Q
  python -X utf8 pv08_backfill.py cleanup-sql --manifest M.json --space-id S   (imprime el SQL que retira lo sembrado)
`--until` es exclusivo: se elige el primer minuto con datos reales del espacio para no reemplazar filas existentes.
"""
from __future__ import annotations

import argparse
import json
import subprocess
import sys
import tempfile
import time
from datetime import UTC, datetime, timedelta, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "edge"))
from spazia_node.envelope import UuidV7Generator, build_message, check_message  # noqa: E402
from spazia_node.transport.local_queue import rule_body  # noqa: E402

LIMA = timezone(timedelta(hours=-5))  # Lima no tiene horario de verano
SCENARIO_BY_WEEKDAY = {0: "normal_day", 1: "normal_day", 2: "heat_wave", 3: "heat_wave", 4: "normal_day", 5: "overcast",
                       6: "normal_day"}


def iso(text: str) -> datetime:
    return datetime.strptime(text, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC)


def generate(first: datetime, until: datetime, seed: int) -> list[dict]:
    """Minutos [first, until) del emulador, con el escenario según el día de la semana en Lima."""
    days = (datetime.now(UTC) - first).days + 1
    per_scenario: dict[str, dict[str, dict]] = {}
    with tempfile.TemporaryDirectory() as tmp:
        for scenario in sorted(set(SCENARIO_BY_WEEKDAY.values())):
            out = Path(tmp) / scenario
            subprocess.run([sys.executable, "-X", "utf8", "-m", "spazia_node.emulator", "--nodes", "1", "--seed", str(seed),
                            "--scenario", scenario, "--backfill", str(days), "--out", str(out)],
                           cwd=ROOT / "edge", check=True, capture_output=True, text=True)
            minutes: dict[str, dict] = {}
            for line in (out / "emu-node-01.jsonl").read_text(encoding="utf-8").splitlines():
                item = json.loads(line)
                if item["topic"].endswith("/readings"):
                    for minute in item["payload"]["readings"]:
                        minutes[minute["ts"]] = minute
            per_scenario[scenario] = minutes
    chosen, t = [], first
    while t < until:
        key = t.strftime("%Y-%m-%dT%H:%M:00Z")
        scenario = SCENARIO_BY_WEEKDAY[t.astimezone(LIMA).weekday()]
        if key in per_scenario[scenario]:
            chosen.append(per_scenario[scenario][key])
        t += timedelta(minutes=1)
    return chosen


def validator():
    from jsonschema import Draft202012Validator
    from referencing import Registry, Resource
    schemas = ROOT / "contracts" / "schemas"
    docs = {name: json.loads((schemas / name).read_text(encoding="utf-8"))
            for name in ("envelope.v1.schema.json", "readings.v1.schema.json")}
    registry = Registry().with_resources((doc["$id"], Resource.from_contents(doc)) for doc in docs.values())
    return Draft202012Validator(docs["readings.v1.schema.json"], registry=registry)


def messages(minutes: list[dict], batch: int) -> list[dict]:
    gen, check, out = UuidV7Generator(), validator(), []
    for start in range(0, len(minutes), batch):
        msg = build_message(gen, datetime.now(UTC), 1, "backfill", {"readings": minutes[start:start + batch]})
        check_message("readings", msg)
        errors = sorted(check.iter_errors(msg), key=str)
        if errors:
            raise SystemExit(f"mensaje fuera de contrato: {errors[0].message[:200]}")
        if len(json.dumps(msg).encode()) > 128 * 1024:
            raise SystemExit("mensaje mayor que 128 KB: baje --batch")
        out.append(msg)
    return out


def summary(minutes: list[dict], msgs: list[dict]) -> dict:
    per_day: dict[str, int] = {}
    for m in minutes:
        day = iso(m["ts"]).astimezone(LIMA).date().isoformat()
        per_day[day] = per_day.get(day, 0) + 1
    return {"minutes": len(minutes), "messages": len(msgs), "first_ts": minutes[0]["ts"] if minutes else None,
            "last_ts": minutes[-1]["ts"] if minutes else None, "max_bytes": max((len(json.dumps(m)) for m in msgs), default=0),
            "minutes_per_lima_day": per_day}


def send(msgs: list[dict], node: str, queue_name: str, profile: str, rate: float, manifest: dict, path: Path) -> None:
    import boto3
    sqs = boto3.Session(profile_name=profile, region_name="us-east-1").client("sqs")
    url = sqs.get_queue_url(QueueName=queue_name)["QueueUrl"]
    sent = manifest.setdefault("sent", [])
    done = {s["first_ts"] for s in sent}  # los msg_id cambian entre corridas; los lotes de minutos no
    for i, msg in enumerate(msgs):
        if msg["readings"][0]["ts"] in done:
            continue
        now = datetime.now(UTC)
        msg = {**msg, "sent_at": now.strftime("%Y-%m-%dT%H:%M:%SZ")}
        body = rule_body(f"v1/{node}/readings", msg, int(now.timestamp() * 1000))
        sqs.send_message(QueueUrl=url, MessageBody=json.dumps(body, ensure_ascii=False))
        sent.append({"msg_id": msg["msg_id"], "first_ts": msg["readings"][0]["ts"], "n": len(msg["readings"])})
        if (i + 1) % 20 == 0 or i + 1 == len(msgs):
            path.write_text(json.dumps(manifest, ensure_ascii=False, indent=1), encoding="utf-8")
            print("enviados", i + 1, "/", len(msgs), flush=True)
        time.sleep(1.0 / rate)


def cleanup_sql(manifest: dict, space: str) -> str:
    """Borra los minutos por msg_id y recalcula horas y días tocados con la misma agregación del núcleo (ReadingStore)."""
    ids = ", ".join(f"'{s['msg_id']}'" for s in manifest.get("sent", []))
    first, until = manifest["from"], manifest["until"]
    agg = ("SELECT space_id, variable_id, {key} AS k, COALESCE(sum(mean::float8 * n), 0) total, min(min) lo, max(max) hi, "
           "CASE WHEN sum(n) > 0 THEN (sum(mean::float8 * n) / sum(n))::real END avg, COALESCE(sum(n), 0)::int cnt "
           f"FROM reading_minute WHERE space_id = '{space}' AND ts >= timestamptz '{first}' - interval '1 day' "
           f"AND ts < timestamptz '{until}' + interval '1 day' GROUP BY 1, 2, 3")
    return "\n".join([
        "BEGIN;",
        f"DELETE FROM reading_minute WHERE space_id = '{space}' AND ts >= timestamptz '{first}' AND ts < timestamptz '{until}' "
        f"AND msg_id IN ({ids});",
        f"DELETE FROM reading_hour WHERE space_id = '{space}' AND hour >= date_trunc('hour', timestamptz '{first}') "
        f"AND hour < timestamptz '{until}' + interval '1 hour';",
        f"DELETE FROM reading_day WHERE space_id = '{space}' AND day >= (timestamptz '{first}' AT TIME ZONE 'America/Lima')::date "
        f"AND day <= (timestamptz '{until}' AT TIME ZONE 'America/Lima')::date;",
        "INSERT INTO reading_hour (space_id, variable_id, hour, sum, min, max, mean, n, computed_at) SELECT space_id, variable_id, "
        "k, total, lo, hi, avg, cnt, now() FROM (" + agg.format(key="date_trunc('hour', ts)") + ") a ON CONFLICT DO NOTHING;",
        "INSERT INTO reading_day (space_id, variable_id, day, sum, min, max, mean, n, computed_at) SELECT space_id, variable_id, "
        "k, total, lo, hi, avg, cnt, now() FROM (" + agg.format(key="(ts AT TIME ZONE 'America/Lima')::date") + ") a "
        "ON CONFLICT DO NOTHING;",
        "COMMIT;"]) + "\n"


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("action", choices=("plan", "send", "cleanup-sql"))
    p.add_argument("--node-id")
    p.add_argument("--space-id")
    p.add_argument("--from", dest="first")
    p.add_argument("--until")
    p.add_argument("--seed", type=int, default=8)
    p.add_argument("--batch", type=int, default=180)
    p.add_argument("--rate", type=float, default=1.0)
    p.add_argument("--queue-name", default="tesis-spazia-prod-ingest")
    p.add_argument("--profile", default="spazia-deploy")
    p.add_argument("--manifest", type=Path, required=True)
    a = p.parse_args()
    if a.action == "cleanup-sql":
        print(cleanup_sql(json.loads(a.manifest.read_text(encoding="utf-8")), a.space_id), end="")
        return
    if a.rate > 4:
        raise SystemExit("--rate no pasa de 4 mensajes por segundo (tope de 5 por nodo)")
    first, until = iso(a.first), iso(a.until)
    minutes = generate(first, until, a.seed)
    msgs = messages(minutes, a.batch)
    manifest = {"node_id": a.node_id, "from": a.first, "until": a.until, "seed": a.seed, "batch": a.batch,
                "generated_at": datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ"), **summary(minutes, msgs)}
    if a.manifest.exists() and a.action == "send":  # reanudación: conserva lo ya enviado
        old = json.loads(a.manifest.read_text(encoding="utf-8"))
        manifest["sent"] = old.get("sent", []) if old.get("from") == a.first and old.get("until") == a.until else []
    a.manifest.write_text(json.dumps(manifest, ensure_ascii=False, indent=1), encoding="utf-8")
    print(json.dumps({k: v for k, v in manifest.items() if k not in ("minutes_per_lima_day", "sent")}))
    print("días (Lima) con minutos:", len(manifest["minutes_per_lima_day"]), "mín/día:",
          min(manifest["minutes_per_lima_day"].values(), default=0))
    if a.action == "send":
        send(msgs, a.node_id, a.queue_name, a.profile, a.rate, manifest, a.manifest)


if __name__ == "__main__":
    main()
