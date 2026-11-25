// INV-05 · Lectura y flujo en vivo solo de los espacios del actor (SPEC-006 R4 en lectura; DLT-037; 03 D-11, D-08).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un operator de A lee /current, /series y /occupancy/series de A; de un espacio activo B (visible) recibe 403;
// de un espacio en borrador C (no visible para quien no es admin) recibe 404, igual que de uno inexistente. El flujo /stream
// le entrega cambios de A y nunca de B, y pedirlo filtrado por B da 403. Sin sesión, 401.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-05_alcance-lectura.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, readingsMsg, stat, minuteFloor, sleep, actor, api, openStream, statesFor,
  ALWAYS_OPEN, uuid, iso, type Queues, type Core,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

test("INV-05 · R4/DLT-037 · lecturas: 200 en su espacio, 403 en uno activo ajeno, 404 en borrador o inexistente, 401 sin sesión", async () => {
  const A = seedSite({ status: "active" }), B = seedSite({ status: "active" }), C = seedSite({ status: "draft" });
  const op = actor("operator", [A.spaceId]);
  const now = Date.now(), from = iso(now - 3600000), to = iso(now);
  const paths = (sid: string) => [
    `/api/v1/spaces/${sid}/current`,
    `/api/v1/spaces/${sid}/series?variable=temperature&from=${from}&to=${to}`,
    `/api/v1/spaces/${sid}/occupancy/series?from=${from}&to=${to}`,
  ];
  for (const p of paths(A.spaceId)) assert.equal((await api(core, "GET", p, op)).status, 200, `propio: ${p}`);
  for (const p of paths(B.spaceId)) {
    const r = await api(core, "GET", p, op);
    assert.equal(r.status, 403, `activo ajeno: ${p}`);
    assert.match(r.headers.get("content-type") ?? "", /application\/problem\+json/, "error RFC 9457");
  }
  for (const p of [...paths(C.spaceId), ...paths(uuid())]) assert.equal((await api(core, "GET", p, op)).status, 404, `no visible: ${p}`);
  assert.equal((await api(core, "GET", paths(A.spaceId)[0], null)).status, 401, "sin sesión");
});

test("INV-05 · R4/D-08 · el flujo en vivo de un operator trae los cambios de su espacio y ninguno del ajeno; filtrar por el ajeno da 403", async () => {
  const A = seedSite({ status: "active", openingHours: ALWAYS_OPEN }), B = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [A.spaceId]);
  const denied = await openStream(core, op, { spaceId: B.spaceId });
  denied.close();
  assert.equal(denied.status, 403, "pedir el flujo filtrado por un espacio ajeno");

  const s = await openStream(core, op);
  assert.equal(s.status, 200);
  try {
    await sleep(1500);
    const since = Date.now();
    const ts = minuteFloor(Date.now());
    await send(q.url, [
      readingsMsg({ nodeId: B.nodeId, receivedAtMs: Date.now() }, { minutes: [[ts, stat(30.5)]] }),
      readingsMsg({ nodeId: A.nodeId, receivedAtMs: Date.now() }, { minutes: [[ts, stat(21.5)]] }),
    ]);
    await waitFor("evento state del espacio propio", () => statesFor(s, A.spaceId, since).length, (n) => n > 0, 30_000, 250);
    await sleep(2500);                                       // margen para que un evento de B, si se filtrara, llegue
    assert.equal(statesFor(s, B.spaceId).length, 0, "ningún evento del espacio ajeno");
    assert.ok(s.events.every((e) => e.event !== "state" || e.data?.space_id === A.spaceId), "solo estados de su espacio");
  } finally { s.close(); }
});

test("INV-05 · R4/D-08 · /stream filtrado por un espacio en borrador o inexistente da 404; /series sin variable da 400", async () => {
  const A = seedSite({ status: "active" }), C = seedSite({ status: "draft" });
  const op = actor("operator", [A.spaceId]);
  for (const id of [C.spaceId, uuid()]) {
    const s = await openStream(core, op, { spaceId: id });
    s.close();
    assert.equal(s.status, 404, `flujo filtrado por espacio no visible ${id}`);
  }
  const now = Date.now();
  const r = await api(core, "GET", `/api/v1/spaces/${A.spaceId}/series?from=${iso(now - 3600000)}&to=${iso(now)}`, op);
  assert.equal(r.status, 400, "serie sin variable");
  assert.match(r.headers.get("content-type") ?? "", /application\/problem\+json/, "error RFC 9457");
});
