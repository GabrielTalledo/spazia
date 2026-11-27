// Lecturas y escrituras de la consola de dispositivos con los tipos generados de contracts/openapi (SPEC-009, X-26).
import type { components } from "../../api/schema";
import { ApiError, getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type DeviceNode = Schemas["Node"];
export type NodeConfigView = Schemas["NodeConfigView"];
export type NodeMetricSeries = Schemas["NodeMetricSeries"];
export type NodeEvent = Schemas["NodeEvent"];
export type DeviceCommand = Schemas["Command"];
export type CommandType = Schemas["CommandCreate"]["type"];
export type Metric = NodeMetricSeries["metric"];
export type Problem = Schemas["Problem"];
export type NodeOnboarding = Schemas["NodeOnboarding"];
export type OnboardingCreate = Schemas["NodeOnboardingCreate"];
export type DisplayMessage = Schemas["DisplayMessage"];
export type DisplayMessageCreate = Schemas["DisplayMessageCreate"];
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

/** Todas las escrituras llevan el token anti-CSRF por el ayudante común (SPEC-003 R9). */
const send = <T>(method: "POST" | "PUT" | "PATCH", url: string, body?: unknown) =>
  sendJson<T>(method, url, body, (status, problem) => new WriteError(status, problem as Partial<Problem>));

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

/** Ruta del administrador (cualquier nodo) o espejo del espacio para el operador (DLT-036). */
const commandsUrl = (id: string, spaceId: string | null | undefined, admin: boolean) =>
  admin || !spaceId
    ? `${nodeUrl(id)}/commands`
    : `/api/v1/spaces/${encodeURIComponent(spaceId)}/nodes/${encodeURIComponent(id)}/commands`;

export const sendCommand = (id: string, spaceId: string | null | undefined, admin: boolean, type: CommandType) =>
  send<DeviceCommand>("POST", commandsUrl(id, spaceId, admin), { type, params: {} });

/** Reenvío con el mismo identificador (SD-04, INV-08): 409 tras tres reenvíos o si ya venció. */
export const resendCommand = (id: string, spaceId: string | null | undefined, admin: boolean, commandId: string) =>
  send<DeviceCommand>("POST", `${commandsUrl(id, spaceId, admin)}/${encodeURIComponent(commandId)}/resend`);

const messagesUrl = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}/display-messages`;

export const listDisplayMessages = (spaceId: string, o?: GetOptions) =>
  getJson<{ items: DisplayMessage[]; next_cursor: string | null }>(withQuery(messagesUrl(spaceId), { limit: 50 }), o);
export const createDisplayMessage = (spaceId: string, body: DisplayMessageCreate) =>
  send<DisplayMessage>("POST", messagesUrl(spaceId), body);
export const cancelDisplayMessage = (spaceId: string, id: string) =>
  send<DisplayMessage>("POST", `${messagesUrl(spaceId)}/${encodeURIComponent(id)}/cancel`);

/** Alta guiada (FE-52): el servidor encadena registro, certificado, política y asignación. */
export const startOnboarding = (body: OnboardingCreate) =>
  send<NodeOnboarding>("POST", "/api/v1/node-onboardings", body);
export const getOnboarding = (id: string, o?: GetOptions) =>
  getJson<NodeOnboarding>(`/api/v1/node-onboardings/${encodeURIComponent(id)}`, o);

export const renameNode = (id: string, displayName: string | null) =>
  send<DeviceNode>("PATCH", nodeUrl(id), { display_name: displayName });

export const quarantineNode = (id: string) => send<DeviceNode>("POST", `${nodeUrl(id)}/quarantine`);
export const releaseQuarantine = (id: string) => send<DeviceNode>("POST", `${nodeUrl(id)}/quarantine/release`);
export const verifyTotp = (code: string) => send<unknown>("POST", "/api/v1/auth/sessions/totp", { code });

export type AuditEntry = Schemas["AuditEntry"];
type UserPage = { items: Schemas["UserAdmin"][]; next_cursor: string | null };

/** Auditoría IoT (FE-61, DLT-019): quién emitió cada orden; solo lectura y solo para el administrador. */
export const listCommandAudit = (o?: GetOptions) =>
  getJson<{ items: AuditEntry[]; next_cursor: string | null }>(
    withQuery("/api/v1/audit-logs", { action: "command.issue", limit: 100 }),
    o,
  );
export const listUserNames = (o?: GetOptions) => getJson<UserPage>(withQuery("/api/v1/users", { limit: 100 }), o);
