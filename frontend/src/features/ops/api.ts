// Lecturas y escrituras de la salud y el respaldo con los tipos generados de contracts/openapi (FE-92, FE-97, CP-30).
// Solo el administrador las consulta; el servidor decide la autorización real.
import type { components, operations } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type PlatformHealth = Schemas["PlatformHealth"];
export type SloStatus = Schemas["SloStatus"];
export type HealthAlarm = Schemas["HealthAlarm"];
export type BackupStatus = Schemas["BackupStatus"];
export type BackupArtifact = Schemas["BackupArtifact"];
export type BackupDrill = Schemas["BackupDrill"];
export type BackupDrillWrite = Schemas["BackupDrillWrite"];
type DrillPage = operations["listBackupDrills"]["responses"][200]["content"]["application/json"];

export const getPlatformHealth = (o?: GetOptions) => getJson<PlatformHealth>("/api/v1/platform-health", o);
export const getBackups = (o?: GetOptions) => getJson<BackupStatus>("/api/v1/backups", o);
export const listDrills = (o?: GetOptions) => getJson<DrillPage>(withQuery("/api/v1/backup-drills", { limit: 10 }), o);
export const recordDrill = (body: BackupDrillWrite) => sendJson<BackupDrill>("POST", "/api/v1/backup-drills", body);
export const updateDrill = (id: string, body: BackupDrillWrite) =>
  sendJson<BackupDrill>("PATCH", `/api/v1/backup-drills/${encodeURIComponent(id)}`, body);

export type CostSummary = Schemas["CostSummary"];
/** Costos del mes por servicio (FE-93); sin mes, el servidor responde el mes en curso. */
export const getCosts = (month: string | undefined, o?: GetOptions) =>
  getJson<CostSummary>(withQuery("/api/v1/costs", { month }), o);
