"""Lanza cp16.py (prod) con la sesion admin SD-11 y el nodo de F3-08 en el entorno, sin imprimirlos."""
import json, os, subprocess, sys
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud")); import lib
W = os.environ["TEMP"] + "/spazia-measure/f3-08"; S = json.load(open(W + "/spaces.json")); node = "b8ad6df9-2dd4-4add-8e10-54414e6f8583"
t = lib.token("admin")
env = dict(os.environ, SPAZIA_BASE_URL=lib.BASE, SPAZIA_ADMIN_COOKIE="__Host-session=" + t["session"], SPAZIA_CSRF_TOKEN=t["csrf"], SPAZIA_ALLOWED_ORIGIN=lib.BASE,
           SPAZIA_NODE_CERT_DIR=W + "/certs", SPAZIA_IOT_ENVIRONMENT="prod", AWS_PAGER="", MSYS_NO_PATHCONV="1", SPAZIA_CP16_NODE=f"{node}:{node}:{S['s2']}")
ep = subprocess.run(["aws", "--profile", "spazia-deploy", "--region", "us-east-1", "iot", "describe-endpoint", "--endpoint-type", "iot:Data-ATS", "--query", "endpointAddress", "--output", "text"], capture_output=True, text=True, env=env).stdout.strip()
env["SPAZIA_IOT_ENDPOINT"] = ep
sys.exit(subprocess.call([sys.executable, "-X", "utf8", os.path.join(os.path.dirname(__file__), "..", "cp-f1", "cp16.py"), "--mode", "prod", "--out-root", W + "/cp"], env=env))
