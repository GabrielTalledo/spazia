"""Una corrida de PV-01 (configuración A o B): flota emulada + receptor del navegador + carga de control + NTP + registros.

A = «60 s, Wi-Fi doméstico, 1 espacio» (1 nodo, sin envío por cambio); B = «60 s + por cambio, 7 espacios» (7 nodos).
Tope de corrida (CAMBIO-005, DLT-042): 10 min; 15 min solo con --abs15 y --reason; nunca más. Salida <= 30 líneas.

Local (en seco):   python tools/measure/pv01/run_pv01.py --cfg A --run 1 --mode local --queue-url URL --core-log ARCHIVO
Prod:              python tools/measure/pv01/run_pv01.py --cfg B --run 2 --mode prod
Variables (sin secretos en la salida): SPAZIA_BASE_URL, SPAZIA_USER_COOKIE, SPAZIA_ADMIN_COOKIE,
SPAZIA_PV01_NODES="thing:uuid:space_id,..." (7), y en prod SPAZIA_IOT_ENDPOINT, SPAZIA_NODE_CERT_DIR,
SPAZIA_IOT_ENVIRONMENT, SPAZIA_LOG_GROUP, AWS_PROFILE (lectura; por defecto `aws`), SPAZIA_NTP_SERVER (opcional).
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import os
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
from measurelib import clock, control_load, logs  # noqa: E402
from measurelib.api import Api  # noqa: E402

CONFIG_CHANGES_PER_CONFIG, ORDERS_PER_CONFIG, RUNS = 100, 100, 3


def parse_nodes(raw: str) -> list[dict]:
    out = []
    for item in [i for i in raw.split(",") if i]:
        parts = item.split(":")
        if len(parts) != 3:
            raise SystemExit("error: SPAZIA_PV01_NODES debe ser thing:uuid:space_id,... (7 entradas)")
        out.append({"thing": parts[0], "uuid": parts[1], "space_id": parts[2]})
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--cfg", choices=("A", "B"), required=True)
    ap.add_argument("--run", type=int, required=True)
    ap.add_argument("--mode", choices=("local", "prod"), required=True)
    ap.add_argument("--minutes", type=int, default=8)
    ap.add_argument("--abs15", action="store_true")
    ap.add_argument("--reason", default="")
    ap.add_argument("--queue-url")
    ap.add_argument("--core-log", type=Path, help="registro del núcleo (local); en prod se lee CloudWatch")
    ap.add_argument("--out-root", type=Path, default=Path(tempfile.gettempdir()) / "spazia-measure")
    ap.add_argument("--seed", type=int, default=1)
    ap.add_argument("--n-config", type=int, default=math.ceil(CONFIG_CHANGES_PER_CONFIG / RUNS))
    ap.add_argument("--n-cmd", type=int, default=math.ceil(ORDERS_PER_CONFIG / RUNS))
    a = ap.parse_args()
    if a.minutes > 15 or (a.minutes > 10 and not (a.abs15 and a.reason)):
        raise SystemExit("error: tope de 10 min por corrida (15 solo con --abs15 y --reason; nunca más): CAMBIO-005/DLT-042")
    base = os.environ.get("SPAZIA_BASE_URL", "http://127.0.0.1:8080")
    nodes = parse_nodes(os.environ.get("SPAZIA_PV01_NODES", ""))
    need = 1 if a.cfg == "A" else 7
    if len(nodes) < need:
        raise SystemExit(f"error: la configuración {a.cfg} necesita {need} nodos en SPAZIA_PV01_NODES")
    nodes = nodes[:need]
    out = a.out_root / f"pv01-{a.cfg}-{a.run}"
    out.mkdir(parents=True, exist_ok=True)
    (out / "nodes.json").write_text(json.dumps({"nodes": nodes}, indent=1), encoding="utf-8")

    ntp_before = clock.offset()
    receiver = subprocess.Popen(["node", str(HERE.parent / "measurelib" / "receiver.mjs"), "--base", base, "--out", str(out / "browser.jsonl"),
                                 "--seconds", str(a.minutes * 60 + 110)], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True)
    time.sleep(4)  # el navegador abre el flujo antes de la primera publicación
    cmd = [sys.executable, "-X", "utf8", str(HERE.parent / "measurelib" / "fleet_runner.py"), "--sink", "local-queue" if a.mode == "local" else "iot",
           "--nodes", str(need), "--node-ids", ",".join(n["thing"] for n in nodes), "--minutes", str(a.minutes), "--seed", str(a.seed),
           "--scenario", "heat_wave", "--on-change", "0" if a.cfg == "A" else "1", "--out", str(out)]
    if a.mode == "local":
        cmd += ["--queue-url", a.queue_url or ""]
    fleet = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    first = fleet.stdout.readline()  # START <ms>
    if not first.startswith("START"):
        print(first + (fleet.stdout.read() or ""))
        return 1
    t_start_ms = int(first.split()[1])
    stop = threading.Event()
    admin = Api(base, "SPAZIA_ADMIN_COOKIE")
    targets = [n["uuid"] for n in nodes]
    dur = a.minutes * 60
    th = [threading.Thread(target=control_load.run, args=(admin, targets, dur, a.n_config, 0, out / "api_config.csv", stop)),
          threading.Thread(target=control_load.run, args=(admin, targets, dur, 0, a.n_cmd, out / "api_cmd.csv", stop))]
    for t in th:
        t.start()
    rest = fleet.communicate()[0]
    stop.set()
    for t in th:
        t.join(timeout=60)
    try:
        receiver.wait(timeout=130)
    except subprocess.TimeoutExpired:
        receiver.kill()
    ntp_after = clock.offset()
    (out / "ntp.json").write_text(json.dumps({"before": ntp_before, "after": ntp_after}, indent=1), encoding="utf-8")
    rows = []
    for f in ("api_config.csv", "api_cmd.csv"):
        if (out / f).exists():
            rows += list(csv.DictReader((out / f).open(encoding="utf-8")))
    with (out / "api.csv").open("w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, control_load.FIELDS)
        w.writeheader()
        w.writerows(rows)
    note = ""
    try:
        end_ms = int(time.time() * 1000) + 60_000
        if a.mode == "local":
            marks, bad = logs.from_file(a.core_log, t_start_ms - 30_000) if a.core_log and a.core_log.exists() else ([], 0)
            note = "" if marks else "sin marcas por salto (registro local ausente o sin líneas de salto)"
        else:
            marks, bad = logs.from_cloudwatch(os.environ["SPAZIA_LOG_GROUP"], t_start_ms - 30_000, end_ms)
    except (RuntimeError, KeyError) as exc:
        marks, bad, note = [], 0, f"marcas por salto no disponibles: {exc}"
    (out / "hops.json").write_text(json.dumps(marks), encoding="utf-8")
    run = json.loads((out / "run.json").read_text(encoding="utf-8"))
    run.update(cfg=a.cfg, run=a.run, mode=a.mode, hop_marks=len(marks), hop_bad_lines=bad, hop_note=note, abs15=a.abs15,
               control={"config_changes": a.n_config, "orders": a.n_cmd})
    (out / "run.json").write_text(json.dumps(run, indent=1), encoding="utf-8")
    print(f"PV-01 {a.cfg}/{a.run} [{a.mode}] semilla={a.seed} min={a.minutes} nodos={need} escenario=heat_wave base={base.split('//')[-1].split('/')[0]}")
    print(rest.strip().splitlines()[-1] if rest.strip() else "")
    print(f"NTP antes={ntp_before['offset_ms']} ms después={ntp_after['offset_ms']} ms (servidor {ntp_before['server']})")
    print(f"control: {sum(r['kind'] == 'config' for r in rows)} cambios, {sum(r['kind'] == 'command' for r in rows)} órdenes; marcas por salto: {len(marks)} {note}")
    print(f"crudos en {out}")
    ana = subprocess.run([sys.executable, "-X", "utf8", str(HERE / "analyze.py"), "--out", str(out / "analisis"), "--proxy-ok"] +
                         (["--label", "MEDIDO (local, datos sintéticos, emulador a 1×, corrida en seco)"] if a.mode == "local" else []) +
                         ["--cfg", a.cfg, str(out)], capture_output=True, text=True)
    print("\n".join(ana.stdout.strip().splitlines()[:14]) or ana.stderr[-600:])
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
