// Lecturas y escrituras de la consola de dispositivos con los tipos generados de contracts/openapi (SPEC-009, X-26).
import type { components } from "../../api/schema";
import { ApiError, getJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type DeviceNode = Schemas["Node"];
export type NodeConfigView = Schemas["NodeConfigView"];
export type NodeMetricSeries = Schemas["NodeMetricSeries"];
export type NodeEvent = Schemas["NodeEvent"];
export type DeviceCommand = Schemas["Command"];
export type CommandType = Schemas["CommandCreate"]["type"];
export type Metric = NodeMetricSeries["metric"];
export type Problem = Schemas["Problem"];
/** La configuración es un documento abierto: se trata como árbol de valores. */
export type ConfigDoc = Record<string, unknown>;

/** Error de escritura con el problema del servidor (422 campo a campo, 403 por TOTP). */
export class WriteError extends ApiError {
  readonly problem: Partial<Problem>;
  constructor(status: number, problem: Partial<Problem>) {
    super(status);
    this.problem = problem;
  }
}

async function send<T>(method: string, url: string, body?: unknown): Promise<T> {
  const respuesta = await fetch(url, {
    method,
    headers: { Accept: "application/json", ...(body === undefined ? {} : { "Content-Type": "application/json" }) },
    credentials: "same-origin",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!respuesta.ok) {
    const problema = (await respuesta.json().catch(() => ({}))) as Partial<Problem>;
    throw new WriteError(respuesta.status, problema);
  }
  return (await respuesta.json().catch(() => ({}))) as T;
}

const nodeUrl = (id: string) => `/api/v1/nodes/${encodeURIComponent(id)}`;

/** Todos los nodos visibles para el actor; el servidor filtra por rol (INV-05). */
export async function listNodes(opciones?: GetOptions): Promise<DeviceNode[]> {
  const todos: DeviceNode[] = [];
  let cursor: string | undefined;
  do {
    const pagina = await getJson<{ items: DeviceNode[]; next_cursor: string | null }>(
      withQuery("/api/v1/nodes", { limit: 100, cursor }),
      opciones,
    );
    todos.push(...pagina.items);
    cursor = pagina.next_cursor ?? undefined;
  } while (cursor);
  return todos;
}

export const getNode = (id: string, o?: GetOptions) => getJson<DeviceNode>(nodeUrl(id), o);
export const getNodeConfig = (id: string, o?: GetOptions) => getJson<NodeConfigView>(`${nodeUrl(id)}/config`, o);

export const getMetricSeries = (id: string, metric: Metric, from: string, to: string, o?: GetOptions) =>
  getJson<NodeMetricSeries>(withQuery(`${nodeUrl(id)}/heartbeats/series`, { metric, from, to }), o);

export const listEvents = (id: string, kind: string | undefined, cursor: string | undefined, o?: GetOptions) =>
  getJson<{ items: NodeEvent[]; next_cursor: string | null }>(
    withQuery(`${nodeUrl(id)}/events`, { kind, cursor, limit: 30 }),
    o,
  );

export const listCommands = (id: string, o?: GetOptions) =>
  getJson<{ items: DeviceCommand[]; next_cursor: string | null }>(
    withQuery(`${nodeUrl(id)}/commands`, { limit: 20 }),
    o,
  );

/** Operador y administrador usan rutas distintas para escribir (SPEC-009 R7). */
export const putConfig = (id: string, spaceId: string | null | undefined, admin: boolean, doc: ConfigDoc) =>
  send<NodeConfigView>(
    "PUT",
    admin || !spaceId
      ? `${nodeUrl(id)}/config`
      : `/api/v1/spaces/${encodeURIComponent(spaceId)}/nodes/${encodeURIComponent(id)}/config`,
    doc,
  );

export const sendCommand = (id: string, spaceId: string | null | undefined, admin: boolean, type: CommandType) =>
  send<DeviceCommand>(
    "POST",
    admin || !spaceId
      ? `${nodeUrl(id)}/commands`
      : `/api/v1/spaces/${encodeURIComponent(spaceId)}/nodes/${encodeURIComponent(id)}/commands`,
    { type, params: {} },
  );

export const renameNode = (id: string, displayName: string | null) =>
  send<DeviceNode>("PATCH", nodeUrl(id), { display_name: displayName });

export const quarantineNode = (id: string) => send<DeviceNode>("POST", `${nodeUrl(id)}/quarantine`);
export const releaseQuarantine = (id: string) => send<DeviceNode>("POST", `${nodeUrl(id)}/quarantine/release`);
export const verifyTotp = (code: string) => send<unknown>("POST", "/api/v1/auth/sessions/totp", { code });
