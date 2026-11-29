"""Nodo emulado en prod por la vía del producto (alta guiada con CSR, FE-52) y su retiro.

Uso: python -X utf8 tools/measure/f4-cloud/node_emu.py onboard|status|offboard DIR_TEMPORAL
DIR_TEMPORAL debe estar fuera del repositorio. La clave del dispositivo se genera ahí, no se imprime ni sale del equipo;
`offboard` retira el nodo, archiva el espacio de prueba y borra la carpeta. Nunca imprime sesiones.
"""
import json, os, shutil, subprocess, sys, time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f2-cloud"))
import lib  # noqa: E402

REPO = Path(__file__).resolve().parents[3]
SPACE_NAME = "QA F4 nodo emulado"


def aws(*a):
    env = dict(os.environ, AWS_PAGER="", MSYS_NO_PATHCONV="1")
    r = subprocess.run(["aws", "--profile", "spazia-deploy", "--region", "us-east-1", *a], capture_output=True, text=True, env=env)
    if r.returncode:
        raise SystemExit("aws %s: %s" % (a[:2], r.stderr[:200]))
    return r.stdout.strip()


def api(method, path, body=None, expect=(200, 201, 202, 204)):
    c, j, *_ = lib.call("admin", method, path, body)
    if c not in expect:
        raise SystemExit(f"{method} {path} -> {c} {json.dumps(j, ensure_ascii=False)[:300]}")
    return j


def onboard(w: Path):
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    from cryptography.x509.oid import NameOID
    if w.resolve().is_relative_to(REPO):
        raise SystemExit("la carpeta temporal no puede estar dentro del repositorio")
    (w / "state").mkdir(parents=True, exist_ok=True)
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)  # el SDK en Windows no carga claves EC
    fd = os.open(w / "device.key", os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    os.write(fd, key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.TraditionalOpenSSL, serialization.NoEncryption()))
    os.close(fd)
    csr = x509.CertificateSigningRequestBuilder().subject_name(
        x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "qa-f4-emulado")])).sign(key, hashes.SHA256())
    space = api("POST", "/api/v1/spaces", {"name": f"{SPACE_NAME} {int(time.time()) % 100000}", "kind": "other", "capacity": 20,
                                           "timezone": "America/Lima", "status": "active", "public_data_enabled": False})
    sid = space["space_id"]
    t0 = time.time()
    view = api("POST", "/api/v1/node-onboardings", {"name": "Nodo QA F4", "hardware_id": "qa-f4-emulado", "space_id": sid,
                                                    "csr_pem": csr.public_bytes(serialization.Encoding.PEM).decode()})
    meta = {"space_id": sid, "node_id": view["node_id"], "onboarding_id": view["node_onboarding_id"], "t_onboard": t0}
    (w / "meta.json").write_text(json.dumps(meta))
    if not view.get("certificate_pem"):
        raise SystemExit(f"alta sin certificado: {view['status']} {view['step']} {view['error_code']}")
    (w / "device.crt").write_text(view["certificate_pem"])
    nid = view["node_id"]
    cfg = {"thing_name": nid, "env": "prod", "state_dir": str(w / "state"), "cert": str(w / "device.crt"), "key": str(w / "device.key"),
           "endpoint": aws("iot", "describe-endpoint", "--endpoint-type", "iot:Data-ATS", "--query", "endpointAddress", "--output", "text"),
           "controllers": {k: "simulated" for k in ("environment_sensor", "display", "buzzer", "count_source")} | {"clock": "real"},
           "mount": {"sensor_head": {"location": "facade", "distance_m": 20, "floor": None},
                     "camera": {"location": "indoor", "distance_m": 20, "floor": None}, "uv_diffuser_factor": None}}
    (w / "node.json").write_text(json.dumps(cfg))
    print(json.dumps(meta | {"status": view["status"], "step": view["step"], "certificate": "emitido"}))


def status(w: Path):
    m = json.loads((w / "meta.json").read_text())
    o = api("GET", f"/api/v1/node-onboardings/{m['onboarding_id']}")
    n = api("GET", f"/api/v1/nodes/{m['node_id']}")
    print(json.dumps({"onboarding": {k: o[k] for k in ("status", "step", "started_at", "first_published_at")},
                      "node": {k: n.get(k) for k in ("status", "online", "agent_version", "model_version", "queue_depth", "config_sync", "has_camera")}}))


def offboard(w: Path):
    m = json.loads((w / "meta.json").read_text())
    nid, sid = m["node_id"], m["space_id"]
    def best_effort(label, fn):  # sin API (corte o despliegue) igual se borra la identidad; lo pendiente se informa
        try:
            print(label, fn())
        except (Exception, SystemExit) as e:
            print(label, "PENDIENTE", type(e).__name__, str(e)[:80])

    best_effort("retiro del nodo", lambda: lib.call("admin", "PATCH", f"/api/v1/nodes/{nid}", {"status": "retired"})[0])
    # certificado y thing propios del nodo de QA (retiro de la identidad): desvincular, desactivar y borrar
    principals = aws("iot", "list-thing-principals", "--thing-name", nid, "--query", "principals", "--output", "json")
    for p in json.loads(principals or "[]"):
        cid = p.split("/")[-1]
        for pol in json.loads(aws("iot", "list-attached-policies", "--target", p, "--query", "policies[].policyName", "--output", "json") or "[]"):
            aws("iot", "detach-policy", "--policy-name", pol, "--target", p)
        aws("iot", "detach-thing-principal", "--thing-name", nid, "--principal", p)
        aws("iot", "update-certificate", "--certificate-id", cid, "--new-status", "REVOKED")
        aws("iot", "delete-certificate", "--certificate-id", cid)
    aws("iot", "delete-thing", "--thing-name", nid)
    def archive():
        s = api("GET", f"/api/v1/spaces/{sid}")
        body = {k: s[k] for k in ("name", "kind", "capacity", "timezone")} | {"status": "archived"}
        return lib.call("admin", "PATCH", f"/api/v1/spaces/{sid}", body)[0]

    best_effort("archivo del espacio", archive)
    for f in ('device.key', 'device.crt'):
        (w / f).unlink(missing_ok=True)
    shutil.rmtree(w, ignore_errors=True)
    print("identidad IoT borrada y carpeta temporal eliminada:", not w.exists())


if __name__ == "__main__":
    {"onboard": onboard, "status": status, "offboard": offboard}[sys.argv[1]](Path(sys.argv[2]))
