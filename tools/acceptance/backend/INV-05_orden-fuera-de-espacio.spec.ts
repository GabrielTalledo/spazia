// INV-05 · Órdenes y configuración solo dentro del espacio del actor (SPEC-006 R4; DLT-036; DLT-037).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un operator de A ordena a su nodo por la ruta espejo de A (202); el nodo de B pedido bajo la ruta de A da 404; la
// ruta de un espacio activo ajeno da 403 y la de uno en borrador 404; la ruta global es solo de admin (403); un user, 403.
// Ninguna petición rechazada publica una orden ni escribe el Shadow.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-05_orden-fuera-de-espacio.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, actor, api, startFakeIot, iotEnv, type Queues, type Core, type FakeIot,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core, iot: FakeIot;
before(async () => { iot = await startFakeIot(); q = await createQueues(); core = await startCore(q.url, iotEnv(iot)); });
after(() => { core?.stop(); iot?.stop(); });

test("INV-05 · R4/DLT-036 · 202 en su nodo; 404, 403 y 403 fuera de su alcance, sin publicar nada", async () => {
  const A = seedSite({ status: "active" }), B = seedSite({ status: "active" }), C = seedSite({ status: "draft" });
  const op = actor("operator", [A.spaceId, C.spaceId]);
  const usr = actor("user", [A.spaceId]);
  const body = { type: "clear_display", params: {} };
  const ok = await api(core, "POST", `/api/v1/spaces/${A.spaceId}/nodes/${A.nodeId}/commands`, op, body);
  assert.equal(ok.status, 202, "su propio nodo por la ruta espejo");
  const writes = () => iot.calls.filter((c) => c.op === "Publish" || c.op === "UpdateThingShadow").length;
  const base = writes();
  const cases: [string, string, unknown, number, string][] = [
    ["POST", `/api/v1/spaces/${A.spaceId}/nodes/${B.nodeId}/commands`, body, 404, "nodo ajeno bajo la ruta de su espacio"],
    ["POST", `/api/v1/spaces/${B.spaceId}/nodes/${B.nodeId}/commands`, body, 403, "espacio activo ajeno"],
    ["POST", `/api/v1/spaces/${C.spaceId}/nodes/${C.nodeId}/commands`, body, 404, "espacio en borrador"],
    ["POST", `/api/v1/nodes/${A.nodeId}/commands`, body, 403, "ruta global solo admin"],
    ["PUT", `/api/v1/spaces/${B.spaceId}/nodes/${B.nodeId}/config`, { schema: "node-config/2", version: 2 }, 403, "configuración en espacio ajeno"],
  ];
  for (const [m, p, b, code, why] of cases) assert.equal((await api(core, m, p, op, b)).status, code, why);
  assert.equal((await api(core, "POST", `/api/v1/spaces/${A.spaceId}/nodes/${A.nodeId}/commands`, usr, body)).status, 403, "rol user");
  assert.equal(writes(), base, "ninguna petición rechazada publica ni escribe en IoT");
});
