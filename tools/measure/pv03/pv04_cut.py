"""PV-04 (5 min, representativo): corte del enlace de un nodo emulado contra IoT prod y comparacion generado/almacenado.
Uso: SPAZIA_NODE_CERT_DIR=... python -X utf8 tools/measure/pv03/pv04_cut.py --out DIR [--minutes 10 --cut-at 60 --cut-for 300]
Nunca imprime sesiones ni claves. Criterios (04 PV-04): 100 % de los minutos generados llegan, 0 duplicados, reconexion <= 60 s.
Alarma local sin nube y orden durante el corte: no se miden aqui (cp16.py cubre la orden)."""
import argparse, csv, json, os, subprocess, sys, time
from datetime import datetime, timezone
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud")); import lib
ap = argparse.ArgumentParser(); ap.add_argument("--out", required=True); ap.add_argument("--node", required=True, help="id del nodo (thing = id)"); ap.add_argument("--space", required=True)
ap.add_argument("--minutes", type=int, default=10); ap.add_argument("--cut-at", type=float, default=60); ap.add_argument("--cut-for", type=float, default=300); a = ap.parse_args()
os.makedirs(a.out, exist_ok=True)
env = dict(os.environ, SPAZIA_IOT_ENVIRONMENT="prod", AWS_PAGER="", MSYS_NO_PATHCONV="1")
ep = subprocess.run(["aws", "--profile", "spazia-deploy", "--region", "us-east-1", "iot", "describe-endpoint", "--endpoint-type", "iot:Data-ATS", "--query", "endpointAddress", "--output", "text"], capture_output=True, text=True, env=env).stdout.strip()
env["SPAZIA_IOT_ENDPOINT"] = ep
runner = os.path.join(os.path.dirname(__file__), "..", "measurelib", "fleet_runner.py")
p = subprocess.Popen([sys.executable, "-X", "utf8", runner, "--sink", "iot", "--nodes", "1", "--node-ids", a.node, "--minutes", str(a.minutes), "--env", "prod",
                      "--cut-at", str(a.cut_at), "--cut-for", str(a.cut_for), "--out", a.out], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env=env)
first = p.stdout.readline(); assert first.startswith("START"), first[:200]
start = int(first.split()[1]); p.communicate(); time.sleep(90)
iso = lambda ms: datetime.fromtimestamp(ms / 1000, timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
c, j, *_ = lib.call("admin", "GET", f"/api/v1/spaces/{a.space}/series?variable=temperature&granularity=minute&from={iso(start)}&to={iso(start + a.minutes * 60000)}")
pts = [x for x in (j or {}).get("points", []) if x.get("n", 0) > 0]
marks = list(csv.DictReader(open(os.path.join(a.out, "marks.csv"), encoding="utf8")))
tel = [m for m in marks if m["kind"] == "readings"]
mn = lambda s: s[:16]
gen = {mn(m["reading_ts"]) for m in tel if m["reading_ts"]}; sto = {mn(x["ts"].replace("Z", "")) for x in pts}
gen = {g.replace("T", "T") for g in gen}
cut_end = start + (a.cut_at + a.cut_for) * 1000
after = [m for m in tel if m["ok"] == "1" and int(m["t_pub_ms"]) >= cut_end]
recon = (min(int(m["t_pub_ms"]) for m in after) - cut_end) / 1000 if after else None
queued = [m for m in tel if m["reading_ts"] and start + a.cut_at * 1000 <= datetime.fromisoformat(m["reading_ts"].replace("Z", "+00:00")).timestamp() * 1000 < cut_end and m["ok"] == "1"]
drain = (max(int(m["t_ack_ms"]) for m in queued) - cut_end) / 1000 if queued else None
nvals = sorted(x["n"] for x in pts)
res = {"status": c, "minutes_generated": len(gen), "minutes_stored": len(sto), "missing": sorted(gen - sto), "extra": sorted(sto - gen),
       "published_msgs": len(tel), "distinct_msg_ids": len({m["msg_id"] for m in tel}), "reconnect_s": recon, "drain_s": drain, "n_per_bucket": nvals,
       "retried_msgs": sum(1 for m in tel if int(m["attempt"]) > 1)}
json.dump(res, open(os.path.join(a.out, "pv04_result.json"), "w"), indent=1)
print(json.dumps({k: v for k, v in res.items() if k != "n_per_bucket"}, ensure_ascii=False))
