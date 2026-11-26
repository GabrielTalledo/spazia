// RF-06 · SPEC-006 R35 (FE-63, D-06, 03 L576/L579) · Cadena local completa con el emulador: sumidero local, núcleo y base de la Compose.
// Escenario protegido (lo mantiene `qa`). Corre solo con la Compose arriba y SPAZIA_ACCEPTANCE_COMPOSE=1 (≈ 25 min reales, DLT-022);
// el núcleo con LOTE-F1-04 y 06 en `main`. Entorno: ver `qa/calibraciones_f1` (compose.env, JAVA_HOME del JDK 21).
// Ejecución: SPAZIA_ACCEPTANCE_COMPOSE=1 node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/edge/RF-06_cadena-local-fuera-de-linea.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { PY, EDGE, procEnv } from "./SPEC-006_emulador-support.spec.ts";
import {
  createQueues, startCore, seedSite, waitFor, sleep, scalar, actor, api, queueTotal, queueAttrs,
  type Queues, type Core,
} from "../backend/SPEC-006_ingest-support.spec.ts";

const ON = process.env.SPAZIA_ACCEPTANCE_COMPOSE === "1";
let q: Queues, core: Core;
before(async () => { if (ON) { q = await createQueues(); core = await startCore(q.url); } });
after(() => core?.stop());

test("RF-06 · 3 nodos emulados con sumidero local: el nodo desconectado pasa a fuera de línea tras 660 s y al volver se entrega su cola; los demás no cambian",
  { skip: ON ? false : "requiere la Compose (SPAZIA_ACCEPTANCE_COMPOSE=1)", timeout: 40 * 60_000 }, async () => {
    const sites = [seedSite({ status: "active" }), seedSite({ status: "active" }), seedSite({ status: "active" })];
    const adm = actor("admin");
    const link = (id: string) => scalar(`SELECT link_state FROM node WHERE node_id='${id}'`);
    const rows = (s: (typeof sites)[0]) => Number(scalar(`SELECT count(*) FROM reading_minute m JOIN variable_catalog v USING (variable_id) WHERE m.space_id='${s.spaceId}' AND v.code='temperature'`));
    const args = ["-X", "utf8", "-m", "spazia_node.emulator", "--nodes", "3", "--node-ids", sites.map((s) => s.nodeId).join(","),
      "--sink", "local-queue", "--queue-url", q.url, "--minutes", "22", "--seed", "11", "--fault", "disconnect:node=1:start=2:duration=13"];
    const p = spawn(PY, args, { cwd: EDGE, env: procEnv() });
    let log = ""; p.stdout.on("data", (d) => (log += d)); p.stderr.on("data", (d) => (log += d));
    const exited = new Promise<number | null>((r) => p.on("exit", r));
    try {
      await waitFor("los 3 nodos en línea", () => sites.map((s) => link(s.nodeId)).join(","), (v) => v === "online,online,online", 240_000, 5000);
      const seenOffline = await waitFor("nodo 1 fuera de línea", () => sites.map((s) => link(s.nodeId)).join(","), (v) => v.startsWith("offline"), 17 * 60_000, 5000);
      assert.equal(seenOffline, "offline,online,online", "solo el nodo desconectado debe pasar a fuera de línea");
      assert.equal((await api(core, "GET", `/api/v1/nodes/${sites[0].nodeId}`, adm)).body.online, false);
      await waitFor("nodo 1 de vuelta", () => link(sites[0].nodeId), (v) => v === "online", 8 * 60_000, 5000);
      assert.equal(await exited, 0, `el emulador terminó con error:\n${log.slice(-500)}`);
      await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000, 3000);
      assert.equal(Number((await queueAttrs(q.dlqUrl, "ApproximateNumberOfMessages")).ApproximateNumberOfMessages), 0, "cola de fallidos vacía");
      await sleep(5000);
      const r = sites.map(rows);
      assert.ok(r[0] >= r[1] - 1 && r[0] >= 18, `el nodo 1 debe cubrir los minutos del corte (${r.join(",")})`);
    } finally { p.kill(); }
  });
