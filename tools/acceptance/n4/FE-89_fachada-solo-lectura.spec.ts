// FE-89 · Fachada SensorThings de solo lectura: interruptor, misma clave, alcance, cuota y consultas acotadas
// (SPEC-030 R13, R14, R16; ADR-0026; INV-05). Escenario protegido: lo escribe y mantiene `qa`.
// Compuerta: ACCEPT_F5=FE-89 (o all). Presupuesto: ≤ 6 min.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, actor, api, scalar, ALWAYS_OPEN, type Site, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { skipOf, enabled, boot, num, brief, adminMfa, setSwitch, sta, ext, apiKey, makePublic, GHOST, type Rig } from "./SPEC-030_n4-support.spec.ts";

const SKIP = skipOf("FE-89");
let rig: Rig, adm: Actor, a: Site, b: Site, c: Site, key: string;
before(async () => {
  if (!enabled("FE-89")) return;
  rig = await boot();
  const site = () => seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"] });
  a = site(); b = site(); c = site();
  makePublic(a.spaceId); makePublic(b.spaceId); // c queda en el ámbito pero sin datos públicos
  adm = adminMfa();
  key = await apiKey(rig, adm, [a.spaceId, c.spaceId]);
});
after(async () => {
  if (rig && adm) await setSwitch(rig, adm, "sensorthings_facade", false).catch(() => {});
  rig?.stop();
});
const paths = () => ["/Things", `/Things('${a.spaceId}')`, "/Datastreams", `/Datastreams('${a.spaceId}~temperature')/Observations`, "/Locations", "/Sensors", "/ObservedProperties"];

test("FE-89 · R13 · apagada por omisión: 404 en toda ruta y método, con o sin clave", { skip: SKIP, timeout: 120_000 }, async () => {
  assert.equal(scalar(`SELECT enabled::text FROM feature_switch WHERE switch_key='sensorthings_facade'`), "false", "semilla apagada");
  for (const p of paths())
    for (const m of ["GET", "POST", "PUT", "PATCH", "DELETE"])
      for (const k of [undefined, key]) {
        const r = await sta(rig, p, k, m);
        assert.equal(r.status, 404, `${m} ${p} ${k ? "con" : "sin"} clave: ${brief(r)}`);
      }
});

test("FE-89 · R16 · solo el administrador cambia el interruptor y cada cambio queda auditado", { skip: SKIP, timeout: 120_000 }, async () => {
  const op = actor("operator", [a.spaceId], { mfa: true });
  const denied = await api(rig.core, "PUT", "/api/v1/feature-switches/sensorthings_facade", op, { enabled: true });
  assert.equal(denied.status, 403, brief(denied));
  assert.equal((await sta(rig, "/Things", key)).status, 404, "sigue apagada");
  const all = () => num(`SELECT count(*) FROM audit_log WHERE actor_id='${adm.userId}'`);
  const t0 = all();
  await setSwitch(rig, adm, "sensorthings_facade", true);
  assert.equal(all() - t0, 1, "una fila de auditoría al encender");
  await setSwitch(rig, adm, "sensorthings_facade", false);
  assert.equal(all() - t0, 2, "una fila de auditoría al apagar");
});

test("FE-89 · R14, INV-05 · misma clave y alcance: fuera de ámbito o sin datos públicos es 404 y no hay nodos", { skip: SKIP, timeout: 180_000 }, async () => {
  await setSwitch(rig, adm, "sensorthings_facade", true);
  assert.equal((await sta(rig, "/Things")).status, 401, "sin clave");
  assert.equal((await sta(rig, "/Things", "spz_aaaaaaaa." + "A".repeat(43))).status, 401, "clave desconocida");
  const narrow = await apiKey(rig, adm, [a.spaceId], { scopes: ["space:read"] });
  assert.equal((await sta(rig, "/Things", narrow)).status, 403, "falta aggregates:read");
  const things = await sta(rig, "/Things", key);
  assert.equal(things.status, 200, brief(things));
  assert.deepEqual(things.body.value.map((t: any) => t["@iot.id"]), [a.spaceId], "solo espacios con datos públicos del ámbito");
  assert.match(things.headers.get("cache-control") ?? "", /no-store/);
  for (const h of ["ratelimit-limit", "ratelimit-remaining", "ratelimit-reset"]) assert.ok(things.headers.get(h) !== null, `cabecera ${h}`);
  for (const id of [b.spaceId, c.spaceId, GHOST])
    for (const p of [`/Things('${id}')`, `/Things('${id}')/Datastreams`, `/Things('${id}')/Locations`, `/Locations('${id}')`,
      `/Datastreams('${id}~temperature')`, `/Datastreams('${id}~temperature')/Observations`, `/Observations('${id}~temperature~1764396000')`]) {
      const r = await sta(rig, p, key);
      assert.equal(r.status, 404, `${p}: ${brief(r)}`);
    }
  for (const p of [...paths(), `/Things('${a.spaceId}')/Datastreams`, `/Datastreams('${a.spaceId}~temperature')`, "/Things?$expand=Datastreams"]) {
    const r = await sta(rig, p, key);
    assert.equal(r.status, 200, `${p}: ${brief(r)}`);
    for (const hidden of [a.nodeId, b.nodeId, c.nodeId, b.spaceId, c.spaceId]) assert.ok(!r.text.includes(hidden), `${p} expone un identificador fuera de alcance o de nodo`);
  }
});

test("FE-89 · R14 · solo lectura (405 con Allow: GET) y consultas fuera de lo admitido (400)", { skip: SKIP, timeout: 120_000 }, async () => {
  await setSwitch(rig, adm, "sensorthings_facade", true);
  const spaces = num("SELECT count(*) FROM space");
  for (const p of paths())
    for (const m of ["POST", "PUT", "PATCH", "DELETE"]) {
      const r = await sta(rig, p, key, m);
      assert.equal(r.status, 405, `${m} ${p}: ${brief(r)}`);
      assert.equal(r.headers.get("allow"), "GET", `Allow en ${m} ${p}`);
    }
  assert.equal(num("SELECT count(*) FROM space"), spaces);
  const obs = `/Datastreams('${a.spaceId}~temperature')/Observations`;
  for (const q of ["/Things?$top=101", "/Things?$top=0", "/Things?$skip=-1", "/Things?$apply=x", "/Things?foo=1", "/Things?$select=secreto",
    "/Things?$expand=Datastreams/Observations", "/Things?$filter=name%20eq%20%27x%27", `${obs}?$filter=result%20gt%203`,
    `${obs}?$filter=phenomenonTime%20eq%202026-11-29T00:00:00Z`, `${obs}?$orderby=result%20asc`]) {
    const r = await sta(rig, q, key);
    assert.equal(r.status, 400, `${q}: ${brief(r)}`);
  }
});

test("FE-89 · R14 · la cuota es la misma que la de la API pública, y con la API pública apagada responde 503", { skip: SKIP, timeout: 180_000 }, async () => {
  await setSwitch(rig, adm, "sensorthings_facade", true);
  const small = await apiKey(rig, adm, [a.spaceId], { quota_per_minute: 3 });
  const s = new Date().getUTCSeconds();
  if (s > 45) await new Promise((r) => setTimeout(r, (61 - s) * 1000)); // las cinco llamadas en un mismo minuto
  assert.equal((await ext(rig, "/api/public/v1/spaces", small)).status, 200);
  assert.equal((await ext(rig, "/api/public/v1/spaces", small)).status, 200);
  assert.equal((await sta(rig, "/Things", small)).status, 200);
  const over = await sta(rig, "/Things", small);
  assert.equal(over.status, 429, `la fachada comparte la cuota: ${brief(over)}`);
  assert.ok(Number(over.headers.get("retry-after")) >= 1);
  assert.equal((await ext(rig, "/api/public/v1/spaces", small)).status, 429);
  await setSwitch(rig, adm, "public_api", false);
  try {
    assert.equal((await sta(rig, "/Things", key)).status, 503);
  } finally {
    await setSwitch(rig, adm, "public_api", true);
  }
});
