"""LOTE-F5-08 · flota en la nube con nodos emulados (FE-53, FE-54, FE-57, FE-59, FE-60; INV-12).

Uso: python -X utf8 fleet_f5.py run <segundos>      (en segundo plano; mantiene history, n1, n2 y n3; stop lo detiene)
     python -X utf8 fleet_f5.py health | rotate | deploy <versión> | decommission | stop
El agente corre desde el árbol (`edge/`) del repositorio, así que `main` debe tener ya el código de F5.
"""
import json
import os
import subprocess
import sys
import time

from common import F5_DIR, ROOT, Run, call, ctx, scalar, wait

C = ctx()
N = C["nodes"]
KEYS = ("history", "n1", "n2", "n3")
AGENT = ROOT / "tools/measure/f4-cloud/node_agent.py"
# La prueba de humo del agente aísla el intérprete (`-I`): las dependencias deben vivir en su propio entorno.
PYTHON = os.environ.get("SPAZIA_AGENT_PYTHON", sys.executable)


def run(seconds):
    end, procs = time.time() + seconds, {}
    for k in KEYS:
        (F5_DIR / "nodes" / k / "stop").unlink(missing_ok=True)
    while time.time() < end:
        for k in KEYS:
            d = F5_DIR / "nodes" / k
            if (d / "stop").exists() or (k in procs and procs[k].poll() is None):
                continue
            if k in procs:
                print(f"{time.strftime('%H:%M:%S')} {k} terminó ({procs[k].returncode}); se relanza", flush=True)
            with open(d / "stdout.log", "ab") as f:
                procs[k] = subprocess.Popen([PYTHON, "-X", "utf8", str(AGENT), str(d), str(end - time.time())], stdout=f, stderr=f)
        if all((F5_DIR / "nodes" / k / "stop").exists() for k in KEYS):
            break
        time.sleep(5)
    for p in procs.values():
        p.wait(timeout=30)


def stop():
    for k in KEYS:
        (F5_DIR / "nodes" / k / "stop").write_text("1")


def node(k):
    return call("admin", "GET", f"/nodes/{N[k]}")[1]


def publishing(r, ids, keys, label):
    """INV-12: cada nodo guarda al menos un minuto nuevo después de la marca."""
    mark = scalar("SELECT to_char(now() AT TIME ZONE 'UTC','YYYY-MM-DD\"T\"HH24:MI:SS\"Z\"')")
    time.sleep(150)
    for k in keys:
        n = scalar(f"SELECT count(*) FROM reading_minute WHERE node_id='{N[k]}' AND ts >= '{mark}'::timestamptz - interval '1 minute'")
        r.check(ids, f"{label}: {k} sigue publicando", n.isdigit() and int(n) > 0, f"filas_nuevas={n}")


def health(r, ids):
    for k in KEYS:
        v = node(k)
        r.check(ids, f"{k} en línea y emulado", v.get("online") and v.get("is_emulated"), f"online={v.get('online')} versión={v.get('agent_version')}")
    h = r.expect(ids, "salud de flota (FE-60)", call("admin", "GET", "/fleet/health"))
    r.check("FE-60", "conteos coherentes", h.get("online", 0) >= 4 and h.get("total") >= h.get("online"), {k: h.get(k) for k in ("total", "online", "offline", "outdated_agent")})
    for mode in ("event", "maintenance", "normal"):
        r.expect("FE-59", f"modo {mode}", call("admin", "PUT", f"/nodes/{N['n1']}/mode", {"mode": mode, "reason": "Verificación de modos"}))
        got = wait(f"modo {mode} en el nodo", lambda: (lambda v: v if v.get("mode") == mode and v.get("config_sync") != "pending" else None)(node("n1")), 180, 10)
        r.check("FE-59", f"modo {mode} aplicado y sincronizado", got, f"mode={got.get('mode')} sync={got.get('config_sync')}")


def rotate(r, ids):
    path = f"/nodes/{N['n1']}/certificates"
    code, body, _, _ = call("admin", "GET", path)
    if code == 404:
        body = call("admin", "GET", f"/nodes/{N['n1']}/certificate")[1]
    old = next(x for x in body.get("items", [body]) if x.get("status") == "active")["certificate_id"]
    v = r.expect(ids, "rotación pedida", call("admin", "POST", f"/nodes/{N['n1']}/certificate/rotate", {}), (200, 201, 202))
    rid = v["rotation_id"]

    def done():
        x = call("admin", "GET", f"/nodes/{N['n1']}/certificate-rotations/{rid}")[1]
        return x if x.get("status") in ("succeeded", "failed", "expired") else None

    x = wait("fin de la rotación", done, 600, 10)
    r.check(ids, "rotación succeeded", x["status"] == "succeeded", f"{x['status']} {x.get('failure_code')}")
    state = scalar(f"SELECT status||'/'||coalesce(revoke_reason,'') FROM node_certificate WHERE certificate_id='{old}'")
    r.check(ids, "certificado anterior revocado", state.startswith("revoked"), state)
    publishing(r, "FE-54,INV-12", KEYS, "tras rotar")


def deploy(r, ids, version):
    resume = node("n1").get("agent_version") == version
    stages = [[N["n1"]], [N["n2"]], [N["n3"]]]

    def launch(promotion):
        return r.expect(ids, f"despliegue {promotion} de {len(stages)} etapas", call("admin", "POST", "/agent-deployments",
                        {"version": version, "stages": stages, "promotion": promotion}), (200, 201, 202))["agent_deployment_id"]

    def state(did, wanted, timeout=900):
        def probe():
            x = call("admin", "GET", f"/agent-deployments/{did}")[1]
            return x if x.get("state") in wanted else None
        return wait(f"estado {wanted}", probe, timeout, 15)

    def brief(x):
        return f"{x.get('state')} etapa={x.get('current_stage')} motivo={x.get('abort_reason')} razón={x.get('failure_ratio')} " + json.dumps(x.get("stages"))[:150]

    if not resume:  # ya hecho: etapa 1, promoción detenida y aborto
        did = launch("manual")
        x = state(did, ("awaiting_promotion", "failed", "aborted"))
        r.check(ids, "etapa 1 termina y espera promoción", x["state"] == "awaiting_promotion", brief(x))
        if x["state"] == "awaiting_promotion":
            r.expect(ids, "aborto provocado", call("admin", "POST", f"/agent-deployments/{did}/abort", {"reason": "Aborto de verificación"}), (200, 202, 204))
            x = state(did, ("aborted", "failed"), 120)
        r.check(ids, "queda abortado", x["state"] == "aborted", brief(x))
        for k in ("n2", "n3"):
            r.check(ids, f"{k} no recibió la versión", node(k).get("agent_version") != version, node(k).get("agent_version"))
        publishing(r, "FE-57,INV-12", KEYS, "tras abortar")
    # el nodo rechaza volver a instalar el mismo contador (anti-reversión): el segundo despliegue va solo a los pendientes
    stages = [s for s in stages if node(next(k for k in N if N[k] == s[0])).get("agent_version") != version]
    did = launch("auto")
    x = state(did, ("succeeded", "failed", "aborted"), 1500)
    r.check(ids, "segundo despliegue completo", x["state"] == "succeeded", brief(x))
    publishing(r, "FE-57,INV-12", KEYS, "tras desplegar")


def decommission(r, ids):
    r.expect(ids, "baja del nodo n3 (FE-53)", call("admin", "POST", f"/nodes/{N['n3']}/decommission", {"reason": "Retiro del nodo emulado"}), (200, 202, 204))
    wait("nodo retirado", lambda: node("n3").get("status") == "retired", 300, 10)
    (F5_DIR / "nodes" / "n3" / "stop").write_text("1")
    left = scalar(f"SELECT count(*) FROM node_certificate WHERE node_id='{N['n3']}' AND status='active'")
    r.check(ids, "sin certificado activo tras la baja", left == "0", f"activos={left}")
    publishing(r, "FE-53,INV-12", ("history", "n1", "n2"), "tras la baja")


if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "run":
        run(float(sys.argv[2]))
    elif cmd == "stop":
        stop()
    else:
        R = Run(f"fleet_{cmd}")
        ids, fn = {"health": ("FE-59,FE-60", health), "rotate": ("FE-54", rotate), "deploy": ("FE-57", deploy), "decommission": ("FE-53", decommission)}[cmd]
        R.step(ids, (lambda r, i: deploy(r, i, sys.argv[2])) if cmd == "deploy" else fn)
        R.end()
