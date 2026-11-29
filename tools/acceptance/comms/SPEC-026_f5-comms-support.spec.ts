// SPEC-026 · Apoyo común de los escenarios protegidos de comunicación y datos abiertos (LOTE-F5-03). Lo mantiene `qa`.
// No contiene requisitos. Caja negra: núcleo real + base de la Compose + emulador de SQS; correo sin proveedor (doble).
//
// Compuerta: ACCEPT_F5=FE-34,FE-90 (o all). Sin ella, o sin entorno, cada prueba queda omitida con su motivo.
// Entorno (una sola corrida con contenedores a la vez en la máquina; candado C:/tmp/spazia-tc.lock):
//   docker compose --env-file infra/local/compose.env -f infra/local/compose.yaml down -v && ... up -d --wait
//   SPAZIA_DB_HOST=127.0.0.1 SPAZIA_DB_PORT=55432 SPAZIA_DB_CONTAINER=tesis-spazia-local-db-1 SPAZIA_APP_PASSWORD, SPAZIA_OWNER_PASSWORD
//   (los de compose.env) JAVA_HOME=$HOME/tools/jdk-21 JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/tmp/jdkuds
//   ACCEPT_F5=all node --experimental-strip-types --test --test-concurrency=1 \
//     tools/acceptance/comms/FE-34_aprobacion-de-envios.spec.ts tools/acceptance/comms/FE-90_datos-abiertos.spec.ts
import assert from "node:assert/strict";
import { createQueues, startCore, run, scalar, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "../backend/SPEC-002_f3-support.spec.ts";

const ENV = await f3Skip();
const GATE = (process.env.ACCEPT_F5 ?? "").split(",").map((s) => s.trim());
export const skipOf = (id: string): string | false =>
  !GATE.includes("all") && !GATE.includes(id) ? `compuerta cerrada: ACCEPT_F5 no incluye ${id}` : ENV;
export const enabled = (id: string): boolean => skipOf(id) === false;

export async function boot(): Promise<Core> {
  const q = await createQueues();
  return startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none", SPAZIA_SCHEDULING_POLL_INTERVAL_MS: "2000" });
}
export function sql(statement: string): void {
  const r = run(statement);
  assert.equal(r.status, 0, `SQL de preparación: ${r.err.split("\n").slice(0, 4).join(" ")}`);
}
export const num = (q: string): number => Number(scalar(q));
export const brief = (r: { status: number; body: unknown }) => `${r.status} ${JSON.stringify(r.body).slice(0, 240)}`;
