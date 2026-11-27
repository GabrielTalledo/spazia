// Lecturas de auditoría y registros con los tipos generados de contracts/openapi (X-26): ninguna forma se declara a mano.
import { getJson, withQuery } from "../../api/http";
import type { components, operations } from "../../api/schema";

export type AuditEntry = components["schemas"]["AuditEntry"];
export type AppLogEntry = components["schemas"]["AppLogEntry"];
export type LogLevel = AppLogEntry["level"];
type AuditPage = operations["listAuditLogs"]["responses"][200]["content"]["application/json"];
type LogPage = operations["listAppLogs"]["responses"][200]["content"]["application/json"];

export const PAGE_SIZE = 50;

export interface AuditFilters {
  actor_id?: string;
  action?: string;
  space_id?: string;
  from?: string;
  to?: string;
}
export interface LogFilters {
  space_id?: string;
  level?: LogLevel;
  correlation_id?: string;
  msg_id?: string;
  from?: string;
  to?: string;
}

export const listAuditLogs = (f: AuditFilters, cursor?: string) =>
  getJson<AuditPage>(withQuery("/api/v1/audit-logs", { ...f, limit: PAGE_SIZE, cursor }));
export const listAppLogs = (f: LogFilters, cursor?: string) =>
  getJson<LogPage>(withQuery("/api/v1/app-logs", { ...f, limit: PAGE_SIZE, cursor }));

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const TRACE_32 = /^[0-9a-f]{32}$/i;
const TRACEPARENT = /^[0-9a-f]{2}-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}$/i;

/** El servidor acepta 32 hexadecimales, un UUID o un `traceparent` completo (AP-17). */
export const isTraceCode = (v: string) => TRACE_32.test(v) || UUID.test(v) || TRACEPARENT.test(v);
export const isMessageCode = (v: string) => UUID.test(v);

/** Día local `AAAA-MM-DD` → inicio del día en ISO; con `finDeDia` es el inicio del día siguiente (intervalo [from, to)). */
export function dayToIso(dia: string, finDeDia = false): string | undefined {
  if (!dia) return undefined;
  const d = new Date(`${dia}T00:00:00`);
  if (Number.isNaN(d.getTime())) return undefined;
  if (finDeDia) d.setDate(d.getDate() + 1);
  return d.toISOString();
}
