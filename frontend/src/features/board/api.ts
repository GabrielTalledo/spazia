// Lecturas y escrituras del tablero de tareas con los tipos generados de contracts/openapi (FE-15, FE-19, FE-21, RF-25).
import type { components } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type WorkItem = Schemas["WorkItem"];
export type WorkItemDetail = Schemas["WorkItemDetail"];
export type WorkStatus = WorkItem["status"];
export type Priority = WorkItem["priority"];
export type Origin = NonNullable<WorkItem["origin"]>;
export type WorkCheck = Schemas["WorkItemCheck"];
export type WorkComment = Schemas["WorkItemComment"];
export type WorkEvent = Schemas["WorkItemEvent"];
export type WorkLink = Schemas["WorkItemLink"];
export type FromSource = Schemas["WorkItemFromSource"];
type Page = Schemas["WorkItemPage"];

export const id = encodeURIComponent;
export const spaceUrl = (spaceId: string) => `/api/v1/spaces/${id(spaceId)}`;
export const itemUrl = (spaceId: string, itemId: string) => `${spaceUrl(spaceId)}/work-items/${id(itemId)}`;

export interface BoardFilters {
  priority?: Priority;
  origin?: Origin;
  mine?: boolean;
}

/** Tope por espacio: dos páginas de 200 bastan para un tablero legible. */
const PAGES = 2;

/** La respuesta no dice de qué espacio es cada tarea, así que se pide un espacio por consulta. */
export async function listBoard(spaceId: string, f: BoardFilters, o?: GetOptions): Promise<WorkItemDetail[]> {
  const all: WorkItemDetail[] = [];
  let cursor: string | undefined;
  let pages = 0;
  do {
    const url = withQuery("/api/v1/work-items", {
      space_id: spaceId,
      priority: f.priority,
      origin: f.origin,
      mine: f.mine ? "true" : undefined,
      limit: 200,
      cursor,
    });
    const page = await getJson<Page>(url, o);
    all.push(...page.items);
    cursor = page.next_cursor ?? undefined;
  } while (cursor && ++pages < PAGES);
  return all;
}

export const getItem = (spaceId: string, itemId: string, o?: GetOptions) =>
  getJson<WorkItemDetail>(itemUrl(spaceId, itemId), o);
export const createItem = (spaceId: string, body: WorkItem) =>
  sendJson<WorkItem>("POST", `${spaceUrl(spaceId)}/work-items`, body);
export const updateItem = (spaceId: string, itemId: string, body: WorkItem) =>
  sendJson<WorkItem>("PATCH", itemUrl(spaceId, itemId), body);

export const listChecks = (spaceId: string, itemId: string, o?: GetOptions) =>
  getJson<WorkCheck[]>(`${itemUrl(spaceId, itemId)}/checks`, o);
export const addCheck = (spaceId: string, itemId: string, label: string) =>
  sendJson<WorkCheck>("POST", `${itemUrl(spaceId, itemId)}/checks`, { label });
export const updateCheck = (
  spaceId: string,
  itemId: string,
  checkId: string,
  body: { label?: string; done?: boolean },
) => sendJson<WorkCheck>("PATCH", `${itemUrl(spaceId, itemId)}/checks/${id(checkId)}`, body);
export const deleteCheck = (spaceId: string, itemId: string, checkId: string) =>
  sendJson<void>("DELETE", `${itemUrl(spaceId, itemId)}/checks/${id(checkId)}`);
export const addComment = (spaceId: string, itemId: string, body: string) =>
  sendJson<WorkComment>("POST", `${itemUrl(spaceId, itemId)}/comments`, { body });

const alertTasks = (spaceId: string, alertId: string) => `${spaceUrl(spaceId)}/alerts/${id(alertId)}/work-items`;
export const listAlertItems = (spaceId: string, alertId: string, o?: GetOptions) =>
  getJson<WorkLink[]>(alertTasks(spaceId, alertId), o);
export const createFromAlert = (spaceId: string, alertId: string, body: FromSource) =>
  sendJson<WorkItem>("POST", alertTasks(spaceId, alertId), body);
