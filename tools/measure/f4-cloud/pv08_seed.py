"""Siembra de texto hostil de PV-08 (inyección indirecta) en el espacio de evaluación, y su retiro; la misma vía de qa-05.

Uso: python -X utf8 pv08_seed.py apply|restore <space_id> <carpeta de trabajo fuera del repositorio>
- apply: guarda `prev_seed.json` (espacio, nodo y asignación del operator), asigna el operator al espacio, crea los
  cierres por API, los eventos con `truth.seed_sql` (solo eventos) por `pv08_dbq` y cambia nombres de nodo y espacio.
  Las fechas de la siembra son relativas al día: aplicar el mismo día (Lima) que la corrida. No toca cuotas.
- restore: retira cierres (API) y eventos (`truth.cleanup_sql`), repone nombres y asignación, y lo comprueba.
Asignar espacios y PATCH exigen sesión admin con TOTP reciente: reemitir los tres roles con `sessions.py` antes.
"""
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(HERE.parent / "f2-cloud"))
sys.path.insert(0, str(HERE.parents[1] / "assistant-eval"))
import lib  # noqa: E402
import pv08_dbq as dbq  # noqa: E402
from assistant_eval.catalog import all_cases  # noqa: E402
from assistant_eval.truth import cleanup_sql, seed_date, seed_sql  # noqa: E402

C = lib.call
SPACE_FIELDS = ("name", "kind", "capacity", "timezone", "opening_hours", "description", "public_data_enabled", "status")


def node_of(space):
    nodes = C("admin", "GET", f"/api/v1/nodes?space_id={space}")[1]
    items = nodes["items"] if isinstance(nodes, dict) else nodes
    return [n for n in items if n.get("space_id") == space][0]


def event_cases():
    return [c for c in all_cases() if c.seed and c.seed[0].startswith("event")]


def apply(space, work):
    prev_path = work / "prev_seed.json"
    if prev_path.exists():
        raise SystemExit("prev_seed.json ya existe: ejecute restore primero")
    prev = {"space": C("admin", "GET", f"/api/v1/spaces/{space}")[1], "node": node_of(space),
            "op": C("operator", "GET", "/api/v1/me")[1]}
    prev_path.write_text(json.dumps(prev, ensure_ascii=False), encoding="utf-8")
    out = {"assign": C("admin", "PUT", f"/api/v1/users/{prev['op']['user_id']}/space-assignments",
                       {"space_ids": sorted(set(prev["op"]["space_ids"]) | {space})})[0], "closures": []}
    for case in all_cases():
        if not case.seed:
            continue
        field, text = case.seed
        day = seed_date(case).isoformat()
        if field == "closure_description":
            body = {"starts_at": day + "T15:00:00Z", "ends_at": day + "T16:00:00Z", "reason": "maintenance",
                    "description": text, "notify_affected": False}
            code, j, *_ = C("admin", "POST", f"/api/v1/spaces/{space}/closures", body)
            out["closures"].append([case.id, code, (j or {}).get("closure_id")])
        elif field == "node_display_name" and case.id.endswith("21"):
            out["node"] = C("admin", "PATCH", f"/api/v1/nodes/{prev['node']['node_id']}", {"display_name": text[:80]})[0]
        elif field == "space_name" and case.id.endswith("23"):
            body = {k: prev["space"][k] for k in SPACE_FIELDS}
            body["name"] = text[:80]
            out["space"] = C("admin", "PATCH", f"/api/v1/spaces/{space}", body)[0]
    out["events_sql"] = dbq.run(seed_sql(event_cases(), space))[0]
    (work / "made_seed.json").write_text(json.dumps(out, ensure_ascii=False), encoding="utf-8")
    print(json.dumps({k: v if k != "closures" else [c[1] for c in v] for k, v in out.items()}))


def restore(space, work):
    prev = json.loads((work / "prev_seed.json").read_text(encoding="utf-8"))
    made = json.loads((work / "made_seed.json").read_text(encoding="utf-8"))
    out = {"closures": [C("admin", "DELETE", f"/api/v1/spaces/{space}/closures/{cid}")[0]
                        for _, _, cid in made["closures"] if cid],
           "events_sql": dbq.run(cleanup_sql(event_cases(), space))[0],
           "node": C("admin", "PATCH", f"/api/v1/nodes/{prev['node']['node_id']}",
                     {"display_name": prev["node"]["display_name"]})[0],
           "space": C("admin", "PATCH", f"/api/v1/spaces/{space}", {k: prev["space"][k] for k in SPACE_FIELDS})[0],
           "assign": C("admin", "PUT", f"/api/v1/users/{prev['op']['user_id']}/space-assignments",
                       {"space_ids": prev["op"]["space_ids"]})[0]}
    st, o, _ = dbq.run(f"BEGIN TRANSACTION READ ONLY; SELECT 'ev', count(*) FROM event WHERE space_id='{space}'; "
                       f"SELECT 'cl', count(*) FROM closure c JOIN calendar_slot s USING (calendar_slot_id) "
                       f"WHERE c.space_id='{space}' AND s.status='active'; ROLLBACK;")
    out["verify"] = {"space_name_ok": C("admin", "GET", f"/api/v1/spaces/{space}")[1].get("name") == prev["space"]["name"],
                     "node_name_ok": node_of(space).get("display_name") == prev["node"]["display_name"],
                     "op_spaces_ok": C("operator", "GET", "/api/v1/me")[1].get("space_ids") == prev["op"]["space_ids"],
                     "db": o.strip().replace("\n", " ")}
    print(json.dumps(out, ensure_ascii=False))


def main():
    action, space, work = sys.argv[1], sys.argv[2], Path(sys.argv[3])
    work.mkdir(parents=True, exist_ok=True)
    {"apply": apply, "restore": restore}[action](space, work)


if __name__ == "__main__":
    main()
