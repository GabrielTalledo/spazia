// FE-90 · Datos abiertos agregados y con supresión (SPEC-030 R17 a R19; ADR-0029). Escenario protegido: lo mantiene `qa`.
// Intención: solo espacios con datos públicos, granularidad ≥ 1 h y k ≥ 5; celdas pequeñas nulas y marcadas; el cero medido se
// publica y la hora sin medición no se vuelve cero; descarga sin clave, en JSON y CSV, sin identificadores; retirado → 404.
// Presupuesto: ≤ 4 min. Entorno y orden de ejecución: ver SPEC-026_f5-comms-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { randomBytes, randomUUID } from "node:crypto";
import { seedSite, actor, api, scalar, ALWAYS_OPEN, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { limaMidnight, limaDate } from "../backend/SPEC-002_f3-support.spec.ts";
import { enabled, skipOf, boot, sql, brief } from "./SPEC-026_f5-comms-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-90")) core = await boot(); });
after(() => core?.stop());

const H = 3_600_000;
const base = () => limaMidnight(1) + 10 * H; // ayer, 10:00 de Lima
const iso = (ms: number) => new Date(ms).toISOString();
const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
const KEYS = ["max", "min", "n", "period_start", "space", "suppressed", "value", "variable"];

function site(isPublic: boolean) {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"] });
  if (isPublic) sql(`UPDATE space SET public_data_enabled=true WHERE space_id='${s.spaceId}';`);
  return s.spaceId;
}
const dataset = (space: string, extra: Record<string, unknown>) => ({
  slug: `acc-${randomBytes(4).toString("hex")}x`, title: "Conjunto de aforo", description: "Agregados por hora.", kind: "occupancy",
  granularity: "hour", space_ids: [space], k_min: 5, license: "CC-BY-4.0", from: limaDate(base()), ...extra,
});
const create = (admin: Actor, body: unknown) => api(core!, "POST", "/api/v1/open-data/datasets", admin, body);
const publish = (admin: Actor, id: string, status: string) => api(core!, "PATCH", `/api/v1/open-data/datasets/${id}`, admin, { status });
const open = async (path: string, accept = "application/json") => {
  const res = await fetch(`http://127.0.0.1:${core!.port}/api/public/v1/open-data${path}`, { headers: { accept } });
  return { status: res.status, headers: res.headers, text: await res.text() };
};
const at = (items: any[], ms: number) => items.filter((i) => Date.parse(i.period_start) === ms);
/** Ruta de filas con el rango civil obligatorio del contrato público (el día de las muestras). */
const rows = (slug: string) => `/datasets/${slug}/rows?from=${limaDate(base())}&to=${limaDate(base())}`;

test("FE-90 · solo espacios con datos públicos, granularidad mínima de una hora y k de al menos 5", { skip: skipOf("FE-90"), timeout: 120_000 }, async () => {
  const admin = actor("admin", [], { mfa: true });
  const open1 = site(true), closed = site(false);
  assert.equal((await create(actor("operator", [open1]), dataset(open1, {}))).status, 403);
  assert.equal((await create(admin, dataset(open1, { granularity: "15min" }))).status, 400);
  assert.equal((await create(admin, dataset(open1, { k_min: 3 }))).status, 400);
  assert.equal((await create(admin, dataset(closed, {}))).status, 422);
  const ok = await create(admin, dataset(open1, {}));
  assert.equal(ok.status, 201, brief(ok));
  assert.equal(ok.body.status, "draft");
  assert.equal((await open(rows(ok.body.slug))).status, 404, "un borrador no se sirve");
  assert.equal((await publish(admin, ok.body.dataset_id, "published")).status, 200);
  const mixed = await create(admin, dataset(open1, { granularity: "day" }));
  assert.equal(mixed.status, 422, `una sola granularidad por espacio y tipo: ${brief(mixed)}`);
});

test("FE-90 · aforo: celdas pequeñas suprimidas, cero medido publicado, sin identificadores, JSON y CSV, y retiro", { skip: skipOf("FE-90"), timeout: 150_000 }, async () => {
  const admin = actor("admin", [], { mfa: true });
  const space = site(true);
  const zone = randomUUID();
  const t = base();
  sql(`INSERT INTO zone (zone_id,space_id,name,version,polygon_px,active,created_at) VALUES ('${zone}','${space}','Cancha',1,'[[0,0],[1,0],[1,1]]',true,now());
INSERT INTO occupancy_hour (space_id,zone_id,hour,mean,max,n_valid,n_expected) VALUES
 ('${space}','${zone}','${iso(t)}',3,3,12,12), ('${space}','${zone}','${iso(t + H)}',12,12,12,12),
 ('${space}','${zone}','${iso(t + 2 * H)}',0,0,12,12), ('${space}','${zone}','${iso(t + 3 * H)}',NULL,NULL,0,12);`);
  const body = dataset(space, {});
  const made = await create(admin, body);
  assert.equal(made.status, 201, brief(made));
  assert.equal((await publish(admin, made.body.dataset_id, "published")).status, 200);

  const list = await open("/datasets");
  assert.equal(list.status, 200);
  assert.ok(list.text.includes(body.slug), "el conjunto publicado se lista sin clave");
  const res = await open(rows(body.slug));
  assert.equal(res.status, 200, res.text.slice(0, 240));
  assert.match(res.headers.get("cache-control") ?? "", /public.*max-age=3600|max-age=3600.*public/);
  const page = JSON.parse(res.text);
  assert.equal(page.slug, body.slug);
  for (const row of page.items) {
    assert.deepEqual(Object.keys(row).sort(), KEYS);
    assert.equal(Date.parse(row.period_start) % H, 0, "periodos de una hora exacta");
    if (row.suppressed) assert.deepEqual([row.value, row.min, row.max, row.n], [null, null, null, null]);
  }
  const name = scalar(`SELECT name FROM space WHERE space_id='${space}'`);
  const [small] = at(page.items, t), [big] = at(page.items, t + H), [zero] = at(page.items, t + 2 * H);
  assert.deepEqual([small?.suppressed, small?.value, small?.space, small?.variable], [true, null, name, "occupancy"]);
  assert.deepEqual([big?.suppressed, big?.value], [false, 12]);
  assert.deepEqual([zero?.suppressed, zero?.value], [false, 0], "cero medido se publica");
  assert.ok(at(page.items, t + 3 * H).every((i) => i.value === null), "sin medición no es cero");
  assert.doesNotMatch(res.text, UUID);

  const csv = await open(rows(body.slug), "text/csv");
  assert.equal(csv.status, 200);
  assert.match(csv.headers.get("content-type") ?? "", /text\/csv/);
  const lines = csv.text.trim().split(/\r?\n/);
  assert.match(lines[0], /suppressed/);
  assert.equal(lines.length - 1, page.items.length);
  assert.doesNotMatch(csv.text, UUID);

  assert.equal((await publish(admin, made.body.dataset_id, "withdrawn")).status, 200);
  assert.equal((await open(rows(body.slug))).status, 404);
  assert.ok(!(await open("/datasets")).text.includes(body.slug));
});

test("FE-90 · ambiente: una hora con menos de k minutos de datos sale suprimida; una completa, publicada", { skip: skipOf("FE-90"), timeout: 150_000 }, async () => {
  const admin = actor("admin", [], { mfa: true });
  const space = site(true);
  const variable = scalar("SELECT variable_id FROM variable_catalog WHERE code='temperature'");
  const node = scalar(`SELECT node_id FROM node_assignment WHERE space_id='${space}' LIMIT 1`);
  const t = base();
  const hour = (start: number, minutes: number, value: number) => `
INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id)
 SELECT '${space}',${variable},'${iso(start)}'::timestamptz + (i * interval '1 minute'),${value},${value},${value},6,'${node}',gen_random_uuid()
   FROM generate_series(0,${minutes - 1}) i;
INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n) VALUES
 ('${space}',${variable},'${iso(start)}',${value * minutes * 6},${value},${value},${value},${minutes * 6});`;
  sql(hour(t, 3, 19) + hour(t + H, 60, 21));
  const body = dataset(space, { kind: "environment", variables: ["temperature"], title: "Conjunto ambiental" });
  const made = await create(admin, body);
  assert.equal(made.status, 201, brief(made));
  assert.equal((await publish(admin, made.body.dataset_id, "published")).status, 200);
  const res = await open(rows(body.slug));
  assert.equal(res.status, 200, res.text.slice(0, 240));
  const items = JSON.parse(res.text).items;
  const [short] = at(items, t), [full] = at(items, t + H);
  assert.deepEqual([short?.suppressed, short?.value, short?.min, short?.max], [true, null, null, null]);
  assert.deepEqual([full?.suppressed, full?.variable], [false, "temperature"]);
  assert.ok(Math.abs(full.value - 21) < 0.01, `media publicada: ${full.value}`);
  assert.doesNotMatch(res.text, UUID);
});
