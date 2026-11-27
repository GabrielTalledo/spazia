"""Prepara certificados y lanza 3 agentes emulados (reloj real, 1x) contra IoT de prod; sin imprimir material de claves."""
import json, os, subprocess, sys, time
W = sys.argv[1]; SEC = int(sys.argv[2]); env = dict(os.environ, AWS_PAGER="", MSYS_NO_PATHCONV="1")
def aws(*a): return subprocess.run(["aws", "--profile", "spazia-deploy", "--region", "us-east-1", *a], capture_output=True, text=True, env=env).stdout.strip()
ep = aws("iot", "describe-endpoint", "--endpoint-type", "iot:Data-ATS", "--query", "endpointAddress", "--output", "text")
things = [f[:-4] for f in os.listdir(W + "/keys") if f.endswith(".key")]
procs = []
for t in things:
    pr = aws("iot", "list-thing-principals", "--thing-name", t, "--query", "principals[0]", "--output", "text")
    cid = pr.split("/")[-1]
    pem = aws("iot", "describe-certificate", "--certificate-id", cid, "--query", "certificateDescription.certificatePem", "--output", "text")
    d = f"{W}/{t}"; os.makedirs(d + "/state", exist_ok=True)
    open(d + "/device.pem.crt", "w").write(pem + "\n")
    cfg = {"thing_name": t, "endpoint": ep, "env": "prod", "state_dir": d + "/state", "cert": d + "/device.pem.crt", "key": f"{W}/keys/{t}.key",
           "controllers": {"environment_sensor": "simulated", "display": "simulated", "buzzer": "simulated", "count_source": "simulated", "clock": "real"},
           "mount": {"sensor_head": {"location": "facade", "distance_m": 20, "floor": None}, "camera": {"location": "indoor", "distance_m": 20, "floor": None}, "uv_diffuser_factor": None}}
    json.dump(cfg, open(d + "/node.json", "w"))
    procs.append(subprocess.Popen([sys.executable, "-X", "utf8", "-m", "spazia_node.service", "--config", d + "/node.json"], stdout=open(d + "/log.txt", "w"), stderr=subprocess.STDOUT))
print("lanzados", len(procs), "a", time.strftime("%H:%M:%SZ", time.gmtime())); sys.stdout.flush()
time.sleep(SEC)
for p in procs: p.terminate()
print("detenidos", [p.wait() for p in procs], time.strftime("%H:%M:%SZ", time.gmtime()))
