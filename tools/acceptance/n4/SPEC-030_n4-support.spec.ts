// SPEC-030 · Apoyo común de los escenarios protegidos de LOTE-F5-07 (FE-62, FE-89, CP-41, CP-42). Lo mantiene `qa`; sin requisitos.
// Caja negra: núcleo real + base de la Compose + emulador de SQS + doble HTTP de IoT.
// Compuerta: ACCEPT_F5=FE-62,FE-89,CP-41,CP-42 (o all). Sin ella, o sin entorno, cada prueba queda omitida con su motivo.
// Entorno (una sola corrida con contenedores a la vez en la máquina; candado C:/tmp/spazia-tc.lock):
//   docker compose --env-file infra/local/compose.env -f infra/local/compose.yaml down -v && ... up -d --wait
//   SPAZIA_DB_HOST=127.0.0.1 SPAZIA_DB_PORT=55432 SPAZIA_DB_CONTAINER=tesis-spazia-local-db-1 SPAZIA_APP_PASSWORD, SPAZIA_OWNER_PASSWORD
//   JAVA_HOME (JDK 21) JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/tmp/jdkuds
//   ACCEPT_F5=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/n4/FE-62_sesion-de-mantenimiento.spec.ts \
//     tools/acceptance/n4/FE-89_fachada-solo-lectura.spec.ts tools/acceptance/n4/CP-41_sensorthings.spec.ts tools/acceptance/n4/CP-42_activos-y-tareas.spec.ts
//   El escenario del nodo (FE-62_diagnostico-en-el-nodo) no usa contenedores ni compuerta de entorno.
import assert from "node:assert/strict";
import {
  createQueues, startCore, startFakeIot, iotEnv, run, scalar, actor, api, type Core, type Actor, type FakeIot,
} from "../backend/SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "../backend/SPEC-002_f3-support.spec.ts";

export const GATE = (process.env.ACCEPT_F5 ?? "").split(",").map((s) => s.trim().toUpperCase());
export const gateClosed = (id: string): string | false =>
  GATE.includes("ALL") || GATE.includes(id) ? false : `compuerta cerrada: ACCEPT_F5 no incluye ${id}`;
const ENV = await f3Skip();
export const skipOf = (id: string): string | false => gateClosed(id) || ENV;
export const enabled = (id: string): boolean => skipOf(id) === false;

export type Rig = { iot: FakeIot; core: Core; queueUrl: string; stop(): void };
export async function boot(): Promise<Rig> {
  const iot = await startFakeIot();
  const q = await createQueues();
  const core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none", SPAZIA_SCHEDULING_POLL_INTERVAL_MS: "2000", ...iotEnv(iot) });
  return { iot, core, queueUrl: q.url, stop: () => { core.stop(); iot.stop(); } };
}
export function sql(statement: string): void {
  const r = run(statement);
  assert.equal(r.status, 0, `SQL de preparación: ${r.err.split("\n").slice(0, 4).join(" ")}`);
}
export const num = (q: string): number => Number(scalar(q));
export const brief = (r: { status: number; body: unknown }) => `${r.status} ${JSON.stringify(r.body).slice(0, 240)}`;
export const adminMfa = (): Actor => actor("admin", [], { mfa: true });
export const GHOST = "00000000-0000-4000-8000-0000000000aa";

/** Filas de auditoría cuyo contenido cumple todas las expresiones (sin distinguir mayúsculas), con actor opcional. */
export function auditRows(parts: string[], actorId?: string): number {
  const where = parts.map((p) => `row(a.*)::text ILIKE '%${p}%'`);
  if (actorId) where.push(`a.actor_id='${actorId}'`);
  return num(`SELECT count(*) FROM audit_log a WHERE ${where.join(" AND ")}`);
}

export async function setSwitch(rig: Rig, admin: Actor, key: string, value: boolean): Promise<void> {
  const r = await api(rig.core, "PUT", `/api/v1/feature-switches/${key}`, admin, { enabled: value });
  assert.equal(r.status, 200, `interruptor ${key}: ${brief(r)}`);
}

// ---------- fachada y API pública (cliente externo: sin cookie, sin Origin) ----------
export type Ext = { status: number; headers: Headers; body: any; text: string };
export async function ext(rig: Rig, path: string, key?: string, method = "GET"): Promise<Ext> {
  const headers: Record<string, string> = { accept: "application/json", ...(key ? { "x-api-key": key } : {}) };
  const write = method !== "GET" && method !== "DELETE";
  if (write) headers["content-type"] = "application/json";
  const res = await fetch(`http://127.0.0.1:${rig.core.port}${path}`, { method, headers, body: write ? "{}" : undefined });
  const text = await res.text();
  let body: any = text;
  try { body = text ? JSON.parse(text) : null; } catch { /* no es JSON */ }
  return { status: res.status, headers: res.headers, body, text };
}
export const STA = "/sensorthings/v1.1";
export const sta = (rig: Rig, path: string, key?: string, method = "GET") => ext(rig, `${STA}${path}`, key, method);

export async function apiKey(rig: Rig, admin: Actor, spaceIds: string[], over: Record<string, unknown> = {}): Promise<string> {
  const r = await api(rig.core, "POST", "/api/v1/api-clients", admin,
    { name: `Cliente ${Math.random().toString(36).slice(2, 10)}`, scopes: ["space:read", "aggregates:read"], quota_per_minute: 600, space_ids: spaceIds, ...over });
  assert.equal(r.status, 201, brief(r));
  return r.body.api_key;
}
export const makePublic = (spaceId: string) => sql(`UPDATE space SET public_data_enabled=true WHERE space_id='${spaceId}';`);
