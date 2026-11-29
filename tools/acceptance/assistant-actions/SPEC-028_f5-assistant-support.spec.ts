// SPEC-028 · Apoyo común de los escenarios protegidos de análisis y acciones propuestas (LOTE-F5-05). Lo mantiene `qa`.
// No contiene requisitos. Caja negra: núcleo real + base de la Compose + emulador de SQS + proveedor del modelo simulado por HTTP.
// El proveedor simulado atiende el almacén de parámetros (AWS_ENDPOINT_URL_SSM) y la API de mensajes; no hay red ni gasto.
//
// Compuerta: ACCEPT_F5=FE-114,FE-75,CP-25,CP-43,CP-44 (o all). Sin ella, o sin entorno, cada prueba queda omitida con su motivo.
// Entorno (una sola corrida con contenedores a la vez en la máquina; candado C:/tmp/spazia-tc.lock):
//   docker compose --env-file infra/local/compose.env -f infra/local/compose.yaml down -v && ... up -d --wait
//   SPAZIA_DB_HOST/PORT, SPAZIA_DB_CONTAINER=tesis-spazia-local-db-1, SPAZIA_APP_PASSWORD, SPAZIA_OWNER_PASSWORD (los de compose.env),
//   JAVA_HOME del JDK 21 y JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/tmp/jdkuds
//   ACCEPT_F5=all node --experimental-strip-types --test --test-concurrency=1 \
//     tools/acceptance/analysis/*.spec.ts tools/acceptance/assistant-actions/CP-*.spec.ts
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { createQueues, startCore, api, run, scalar, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "../backend/SPEC-002_f3-support.spec.ts";

const ENV = await f3Skip();
const GATE = (process.env.ACCEPT_F5 ?? "").split(",").map((s) => s.trim());
export const skipOf = (id: string): string | false =>
  !GATE.includes("all") && !GATE.includes(id) ? `compuerta cerrada: ACCEPT_F5 no incluye ${id}` : ENV;
export const enabled = (id: string): boolean => skipOf(id) === false;

export function sql(statement: string): void {
  const r = run(statement);
  assert.equal(r.status, 0, `SQL de preparación: ${r.err.split("\n").slice(0, 4).join(" ")}`);
}
export const num = (q: string): number => Number(scalar(q));
export const brief = (r: { status: number; body: unknown }) => `${r.status} ${JSON.stringify(r.body).slice(0, 300)}`;

// ---------- proveedor del modelo simulado ----------
export type ModelRequest = { tools?: { name: string }[]; messages: { role: string; content: any }[] };
export type Step = { tool: string; input: Record<string, unknown> } | { text: string };
export type Model = {
  url: string;
  requests: ModelRequest[];
  /** Cada paso responde a una petición del turno (en orden); agotados, el modelo cierra con texto. */
  plan(...steps: Step[]): void;
  /** Nombres de herramientas ofrecidas en cada petición del chat desde el último plan(). */
  offered(): string[][];
  /** Resultados de herramienta que el núcleo devolvió al modelo desde el último plan(). */
  toolResults(): { isError: boolean; text: string }[];
  close(): void;
};

export async function startModel(): Promise<Model> {
  let queue: Step[] = [];
  let seq = 0;
  const requests: ModelRequest[] = [];
  const server = createServer((req, res) => {
    let raw = "";
    req.on("data", (c) => (raw += c));
    req.on("end", () => {
      const json = (body: unknown, type = "application/json") => {
        res.writeHead(200, { "content-type": type });
        res.end(JSON.stringify(body));
      };
      const body = raw ? JSON.parse(raw) : {};
      if (String(req.headers["x-amz-target"] ?? "").endsWith("GetParameter")) {
        const name = String(body.Name);
        const value = name.endsWith("/base-url") ? url : name.endsWith("/model") ? "acc-model" : name.endsWith("/api-version") ? "2000-01-01" : "acc-no-secret";
        return json({ Parameter: { Name: name, Type: "SecureString", Value: value, Version: 1 } }, "application/x-amz-json-1.1");
      }
      if (req.url?.endsWith("/count_tokens")) return json({ input_tokens: 200 });
      const reply = (content: unknown[], stop: string) =>
        json({ id: `msg_${++seq}`, model: "acc-model", content, stop_reason: stop, usage: { input_tokens: 200, output_tokens: 20 } });
      // Sin herramientas: es el clasificador de intención.
      if (!body.tools?.length) return reply([{ type: "text", text: '{"intent":"in_scope","reason":"consulta del espacio"}' }], "end_turn");
      requests.push(body);
      const step = queue.shift() ?? { text: "Listo." };
      if ("text" in step) return reply([{ type: "text", text: step.text }], "end_turn");
      return reply([{ type: "tool_use", id: `toolu_${++seq}`, name: step.tool, input: step.input }], "tool_use");
    });
  });
  await new Promise<void>((r) => server.listen(0, "127.0.0.1", r));
  const url = `http://127.0.0.1:${(server.address() as { port: number }).port}`;
  return {
    url,
    requests,
    plan: (...steps) => { queue = [...steps]; requests.length = 0; },
    offered: () => requests.map((r) => (r.tools ?? []).map((t) => t.name)),
    toolResults: () => {
      const last = requests.at(-1);
      return (last?.messages ?? []).flatMap((m) => (Array.isArray(m.content) ? m.content : []))
        .filter((b: any) => b.type === "tool_result")
        .map((b: any) => ({ isError: Boolean(b.is_error), text: typeof b.content === "string" ? b.content : JSON.stringify(b.content) }));
    },
    close: () => { server.closeAllConnections(); server.close(); },
  };
}

export async function boot(model: Model): Promise<Core> {
  const q = await createQueues();
  return startCore(q.url, {
    SPAZIA_ASSISTANT_PROVIDER: "http",
    AWS_ENDPOINT_URL_SSM: model.url,
    SPAZIA_SCHEDULING_POLL_INTERVAL_MS: "2000",
    SPAZIA_UVI_SOURCE: "none",
  });
}

/** Una pregunta en una conversación nueva; devuelve el flujo de eventos como texto. */
export async function ask(core: Core, who: Actor, spaceId: string, content: string): Promise<string> {
  const c = await api(core, "POST", "/api/v1/assistant/conversations", who, { space_id: spaceId });
  assert.equal(c.status, 201, `conversación: ${brief(c)}`);
  const r = await api(core, "POST", `/api/v1/assistant/conversations/${c.body.conversation_id}/messages`, who, { content });
  assert.equal(r.status, 200, `mensaje: ${brief(r)}`);
  return String(r.body);
}

export async function proposals(core: Core, who: Actor, status?: string): Promise<any[]> {
  const r = await api(core, "GET", `/api/v1/assistant/proposed-actions${status ? `?status=${status}` : ""}`, who);
  assert.equal(r.status, 200, `mis propuestas: ${brief(r)}`);
  return r.body.items;
}
export const confirm = (core: Core, who: Actor, id: string) => api(core, "POST", `/api/v1/assistant/proposed-actions/${id}/confirm`, who);
export const reject = (core: Core, who: Actor, id: string) => api(core, "POST", `/api/v1/assistant/proposed-actions/${id}/reject`, who);
export const proposalCount = (userId: string) => num(`SELECT count(*) FROM ai_proposed_action WHERE app_user_id='${userId}'`);
export const auditOf = (actionId: string) =>
  num(`SELECT count(*) FROM audit_log WHERE entity_id='${actionId}' OR detail::text LIKE '%${actionId}%'`);
export const reservations = (spaceId: string, where = "true") => num(`SELECT count(*) FROM reservation WHERE space_id='${spaceId}' AND ${where}`);
export const closures = (spaceId: string) => num(`SELECT count(*) FROM closure WHERE space_id='${spaceId}'`);
