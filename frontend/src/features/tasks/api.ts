// Lecturas y escrituras de las tareas programadas con los tipos generados de contracts/openapi (FE-118, DLT-036, X-26).
// El administrador usa las rutas globales; el operador, las de su espacio. El cambio acepta campos sueltos (pausar, editar).
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";
import type { components, operations } from "../../api/schema";

type Schemas = components["schemas"];
export type ScheduledTask = Schemas["ScheduledTask"];
export type TaskRun = Schemas["TaskRun"];
export type TaskKind = ScheduledTask["kind"];
export type RunStatus = TaskRun["status"];
export type TaskWrite = Partial<ScheduledTask>;
export type Notice = Schemas["Notice"];
type TaskPage = operations["listScheduledTasks"]["responses"][200]["content"]["application/json"];
type RunPage = operations["listTaskRuns"]["responses"][200]["content"]["application/json"];

export const PAGE_SIZE = 50;
const spaceUrl = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}/scheduled-tasks`;

/** Administrador: todas las tareas o las de un espacio; operador: siempre las de un espacio. */
export const listTasks = (spaceId: string | undefined, admin: boolean, cursor?: string, o?: GetOptions) =>
  admin
    ? getJson<TaskPage>(withQuery("/api/v1/scheduled-tasks", { space_id: spaceId, limit: PAGE_SIZE, cursor }), o)
    : getJson<TaskPage>(withQuery(spaceUrl(spaceId ?? ""), { limit: PAGE_SIZE, cursor }), o);

export const createTask = (body: TaskWrite, admin: boolean) =>
  sendJson<ScheduledTask>("POST", admin ? "/api/v1/scheduled-tasks" : spaceUrl(body.space_id ?? ""), body);

export const updateTask = (task: ScheduledTask, body: TaskWrite, admin: boolean) => {
  const id = encodeURIComponent(task.scheduled_task_id ?? "");
  const url = admin ? `/api/v1/scheduled-tasks/${id}` : `${spaceUrl(task.space_id ?? "")}/${id}`;
  return sendJson<ScheduledTask>("PATCH", url, body);
};

export const listRuns = (taskId: string, cursor?: string, o?: GetOptions) =>
  getJson<RunPage>(withQuery(`/api/v1/scheduled-tasks/${encodeURIComponent(taskId)}/runs`, { limit: 20, cursor }), o);

/** Avisos del espacio; el personal recibe también los borradores, que son los únicos que se pueden programar. */
export const listDraftNotices = async (spaceId: string, o?: GetOptions) =>
  (await getJson<Notice[]>(`/api/v1/spaces/${encodeURIComponent(spaceId)}/notices`, o)).filter(
    (n) => n.status === "draft" && n.notice_id,
  );
