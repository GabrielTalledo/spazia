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

export type ReportSummary = Schemas["ReportSummary"];
export type SummaryParagraph = ReportSummary["paragraphs"][number];
const summaryUrl = (spaceId: string, reportId: string) => `${base(spaceId)}/${encodeURIComponent(reportId)}/summary`;
export type ReportInsightSet = Schemas["ReportInsightSet"];

/** Lectura por reglas del reporte (FE-115): no usa modelo ni cuesta; sirve también con la IA apagada. */
export const getInsights = (spaceId: string, reportId: string, o?: GetOptions) =>
  getJson<ReportInsightSet>(`${base(spaceId)}/${encodeURIComponent(reportId)}/insights`, o);

/** Resumen vigente del reporte (FE-115); 404 significa que aún no se generó ninguno. */
export const getSummary = (spaceId: string, reportId: string, o?: GetOptions) =>
  getJson<ReportSummary>(summaryUrl(spaceId, reportId), o);
/** Pide la narración; `force` ignora la caché y cuenta contra el límite diario de regeneraciones. */
export const generateSummary = (spaceId: string, reportId: string, force: boolean) =>
  sendJson<ReportSummary>("POST", summaryUrl(spaceId, reportId), force ? { force: true } : undefined);
/** Publica el resumen: el servidor rechaza con 409 si queda alguna cifra sin verificar. */
export const publishSummary = (spaceId: string, reportId: string) =>
  sendJson<ReportSummary>("POST", `${summaryUrl(spaceId, reportId)}/publish`);
