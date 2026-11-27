"""Alta de 3 nodos emulados en prod (zonas + scripts/provision-node). No imprime sesión ni claves."""
import json, os, subprocess, sys
import lib
W = sys.argv[1]; os.makedirs(W, exist_ok=True)
SP = ["fe74084c-408a-4da2-a2c3-654dfd359641", "8cf18755-205d-4625-936f-f56aa27ed1f6", "46984b45-457a-40eb-a827-ae5fcd532eda"]
for s in SP[1:]:
    c, j, *_ = lib.call("admin", "GET", f"/api/v1/spaces/{s}/zones")
    if not j: print("zona", lib.call("admin", "POST", f"/api/v1/spaces/{s}/zones", {"name": "Zona principal", "polygon_px": [[0, 0], [100, 0], [100, 100], [0, 100]]})[0])
json.dump({"nodes": [{"seed_key": f"qa-f2-nube-{i}", "space_id": s, "emulated": True} for i, s in enumerate(SP, 1)]}, open(W + "/seed.json", "w"))
env = dict(os.environ, SPAZIA_ADMIN_SESSION=lib.token("admin")["session"], SPAZIA_API_URL=lib.BASE, AWS_PROFILE="spazia-deploy", AWS_REGION="us-east-1", MSYS_NO_PATHCONV="1")
r = subprocess.run([sys.executable, "-X", "utf8", "../../../scripts/provision-node", "--seed-file", W + "/seed.json", "--key-dir", W + "/keys", "--env", "prod"], capture_output=True, text=True, env=env)
print(r.returncode); print((r.stdout + r.stderr)[:900])
