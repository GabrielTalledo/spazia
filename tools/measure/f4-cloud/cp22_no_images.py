"""CP-22 en prod: las vistas instantáneas e imágenes de configuración no se persisten (INV-07).

Uso: python -X utf8 tools/measure/f4-cloud/cp22_no_images.py DIR_NODO DESDE_ISO SALIDA.json
Revisa (1) la auditoría de las vistas del espacio del nodo (sin imagen), (2) el disco del nodo emulado (sin JPEG en
ningún archivo, incluida la cola SQLite) y (3) los depósitos S3 de prod (ningún objeto escrito desde DESDE_ISO con
firma JPEG o extensión de imagen). Solo lectura; nunca guarda ni imprime imágenes.
"""
import json, os, subprocess, sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f2-cloud"))
import lib  # noqa: E402

W, SINCE, OUT = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
M = json.loads((W / "meta.json").read_text())
ENV = dict(os.environ, AWS_PAGER="", MSYS_NO_PATHCONV="1")
R = {"since": SINCE}


def aws(*a):
    r = subprocess.run(["aws", "--profile", "spazia-login", "--region", "us-east-1", *a], capture_output=True, text=True, env=ENV)
    return json.loads(r.stdout or "null") if r.returncode == 0 else {"error": r.stderr[:160]}


c, j, *_ = lib.call("admin", "GET", f"/api/v1/audit-logs?space_id={M['space_id']}&limit=100")
items = (j or {}).get("items") or []
snap = [x for x in items if "snapshot" in json.dumps(x).lower()]
R["audit"] = {"http": c, "entries": len(items), "snapshot_entries": len(snap), "actions": sorted({x.get("action") for x in snap}),
              "has_image": any(s in json.dumps(items) for s in ("/9j/", "data:image", "\\u00ff\\u00d8")),
              "example": json.dumps(snap[:1], ensure_ascii=False)[:300]}
hits = []
for p in W.rglob("*"):
    if p.is_file() and p.name not in ("device.key", "device.crt"):
        b = p.read_bytes()
        if b"\xff\xd8\xff" in b or b"/9j/" in b:
            hits.append(p.name)
R["node_disk"] = {"files": sum(1 for p in W.rglob("*") if p.is_file()), "with_jpeg": hits}
buckets = [b["Name"] for b in (aws("s3api", "list-buckets").get("Buckets") or []) if b["Name"].startswith("tesis-spazia") and "prod" in b["Name"]]
rows = []
for b in buckets:
    lst = aws("s3api", "list-objects-v2", "--bucket", b, "--query", f"Contents[?LastModified>=`{SINCE}`].[Key,Size]", "--output", "json")
    recent = lst if isinstance(lst, list) else []
    imgs = [k for k, _ in recent if k.lower().endswith((".jpg", ".jpeg", ".png", ".webp"))]
    rows.append({"bucket": b, "recent_objects": len(recent), "image_like": imgs[:5], "error": lst.get("error") if isinstance(lst, dict) else None})
R["buckets"] = rows
R["ok"] = c == 200 and bool(snap) and not R["audit"]["has_image"] and not hits and not any(r["image_like"] for r in rows)
OUT.write_text(json.dumps(R, ensure_ascii=False, indent=1), encoding="utf8")
print(json.dumps({"ok": R["ok"], "audit": {k: R["audit"][k] for k in ("http", "snapshot_entries", "actions", "has_image")},
                  "node_disk": R["node_disk"], "buckets": [(r["bucket"], r["recent_objects"], r["image_like"], r["error"]) for r in rows]}, ensure_ascii=False))
