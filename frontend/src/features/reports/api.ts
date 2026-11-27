// Lecturas y escrituras de los reportes con los tipos generados de contracts/openapi (FE-73, F-05, X-26).
// La descarga no entrega el archivo: devuelve un enlace temporal firmado que la persona abre en otra pestaña.
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";
import type { components, operations } from "../../api/schema";

type Schemas = components["schemas"];
export type Report = Schemas["Report"];
export type ReportCreate = Schemas["ReportCreate"];
export type ReportKind = ReportCreate["kind"];
export type ReportFormat = ReportCreate["format"];
export type ReportSection = NonNullable<ReportCreate["sections"]>[number];
export type ReportStatus = Report["status"];
export type Download = Schemas["Download"];
type ReportPage = operations["listReports"]["responses"][200]["content"]["application/json"];

export const PAGE_SIZE = 20;
const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}/reports`;

export const listReports = (spaceId: string, cursor?: string, o?: GetOptions) =>
  getJson<ReportPage>(withQuery(base(spaceId), { limit: PAGE_SIZE, cursor }), o);
export const requestReport = (spaceId: string, body: ReportCreate) => sendJson<Report>("POST", base(spaceId), body);
export const downloadReport = (spaceId: string, reportId: string) =>
  getJson<Download>(`${base(spaceId)}/${encodeURIComponent(reportId)}/download`);
