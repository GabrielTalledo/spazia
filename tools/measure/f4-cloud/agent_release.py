"""Registra en prod una versión del agente del nodo (DPR-072) con su artefacto y su `params_schema`, por la vía del producto.

Uso: [AGENT_VERSION=x.y.z] python -X utf8 tools/measure/f4-cloud/agent_release.py RUEDA.whl ESQUEMA.json SALIDA.json [MANIFIESTO.json]
Sube el artefacto con la URL prefirmada (no se imprime), pide la verificación y descarga el manifiesto para que el tesista
lo firme (AA-08: aquí nunca se firma). La versión queda ocupada de forma irreversible.
"""
import base64, hashlib, json, os, sys, urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f2-cloud"))
import lib  # noqa: E402

whl, schema_path, out = Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])
manifest_out = Path(sys.argv[4]) if len(sys.argv) > 4 else None
data = whl.read_bytes()
sha = hashlib.sha256(data).hexdigest()
schema = json.loads(schema_path.read_text(encoding="utf8"))
canon = json.dumps(schema, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode()
rep = {"artifact": whl.name, "size_bytes": len(data), "sha256": sha, "params_schema_sha256_local": hashlib.sha256(canon).hexdigest(),
       "params_schema_bytes": len(canon)}
c, j, *_ = lib.call("admin", "GET", "/api/v1/agent-releases")
rep["before"] = {"http": c, "versions": [(x.get("version"), x.get("status"), x.get("artifact_status")) for x in (j or {}).get("items", [])]}
body = {"version": os.environ.get("AGENT_VERSION", "0.1.0"), "size_bytes": len(data), "sha256": sha, "min_agent_version": "0.1.0", "params_schema": schema}  # el núcleo la exige (400) aunque el contrato no la marca requerida
c, j, *_ = lib.call("admin", "POST", "/api/v1/agent-releases", body)
up = (j or {}).pop("upload", None) if isinstance(j, dict) else None
rep["register"] = {"http": c, "body": j}
if c == 201 and up:
    req = urllib.request.Request(up["url"], data=data, method="PUT", headers=dict(up["headers"]))
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            rep["upload_http"] = r.status
    except urllib.error.HTTPError as e:
        rep["upload_http"] = e.code
    rep["upload_checksum_matches"] = up["headers"].get("x-amz-checksum-sha256") == base64.b64encode(bytes.fromhex(sha)).decode()
    rid = j["agent_release_id"]
    c, v, *_ = lib.call("admin", "POST", f"/api/v1/agent-releases/{rid}/artifact/verify")
    rep["verify"] = {"http": c, "body": v}
    c, m, _h, raw = lib.call("admin", "GET", f"/api/v1/agent-releases/{rid}/manifest")
    rep["manifest"] = {"http": c, "body": m}
    if manifest_out and c == 200:
        manifest_out.write_bytes(raw)  # bytes exactos: la firma se calcula sobre ellos
out.write_text(json.dumps(rep, ensure_ascii=False, indent=1), encoding="utf8")
print(json.dumps({k: rep.get(k) for k in ("size_bytes", "sha256", "params_schema_sha256_local", "upload_http", "upload_checksum_matches")}))
for k in ("register", "verify", "manifest"):
    if k in rep:
        print(k, rep[k]["http"], json.dumps(rep[k]["body"], ensure_ascii=False)[:400])
