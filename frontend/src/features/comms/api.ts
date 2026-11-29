// Lecturas y escrituras de Comunicaciones con los tipos generados de contracts/openapi (FE-28, FE-29, FE-33, FE-35, FE-113).
import type { components, operations } from "../../api/schema";
import { getJson, ProblemError, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Notice = Schemas["Notice"];
export type NoticeKind = Notice["kind"];
type DraftOnly = "audience" | "send_email" | "template_id" | "variables";
/** Escritura de un aviso: lo que solo se decide en borrador puede faltar. */
export type NoticeWrite = Omit<Notice, DraftOnly> & Partial<Pick<Notice, DraftOnly>>;
export type NoticeAudience = Schemas["NoticeAudience"];
export type DeliveryStats = Schemas["DeliveryStats"];
export type MessageTemplate = Schemas["MessageTemplate"];
export type TemplateWrite = Schemas["MessageTemplateWrite"];
export type VariableName = Schemas["TemplateVariableName"];
export type Rendered = Schemas["RenderedMessage"];
export type DailyReport = Schemas["DailyOpsReport"];
type AudiencePreview = Schemas["NoticeAudiencePreview"];
type TemplatePage = operations["listMessageTemplates"]["responses"][200]["content"]["application/json"];
type DailyPage = operations["listDailyOpsReports"]["responses"][200]["content"]["application/json"];

export const id = encodeURIComponent;
const base = (spaceId: string) => `/api/v1/spaces/${id(spaceId)}`;
export const send = <T>(method: "POST" | "PATCH" | "DELETE", url: string, body?: unknown) =>
  sendJson<T>(method, url, body, (status, problem) => new ProblemError(status, problem as ProblemError["problem"]));

export const listNotices = (spaceId: string, o?: GetOptions) =>
  getJson<Notice[]>(withQuery(`${base(spaceId)}/notices`, { include_expired: "true" }), o);
export const createNotice = (spaceId: string, n: NoticeWrite) => send<Notice>("POST", `${base(spaceId)}/notices`, n);
export const updateNotice = (spaceId: string, noticeId: string, n: NoticeWrite) =>
  send<Notice>("PATCH", `${base(spaceId)}/notices/${id(noticeId)}`, n);
export const previewAudience = (spaceId: string, audience: NoticeAudience) =>
  send<AudiencePreview>("POST", `${base(spaceId)}/notice-audience-preview`, audience);

const templates = (spaceId: string) => `${base(spaceId)}/message-templates`;
export const listTemplates = (spaceId: string, o?: GetOptions) => getJson<TemplatePage>(templates(spaceId), o);
export const createTemplate = (spaceId: string, t: TemplateWrite) =>
  send<MessageTemplate>("POST", templates(spaceId), t);
export const updateTemplate = (spaceId: string, templateId: string, t: TemplateWrite) =>
  send<MessageTemplate>("PATCH", `${templates(spaceId)}/${id(templateId)}`, t);
export const deleteTemplate = (spaceId: string, templateId: string) =>
  send<void>("DELETE", `${templates(spaceId)}/${id(templateId)}`);
export const renderTemplate = (spaceId: string, templateId: string, variables: Record<string, string>) =>
  send<Rendered>("POST", `${templates(spaceId)}/${id(templateId)}/render`, { variables });

export const listDailyReports = (spaceId: string, from: string, to: string, o?: GetOptions) =>
  getJson<DailyPage>(withQuery(`${base(spaceId)}/daily-ops-reports`, { from, to }), o);
export const getDailyReport = (spaceId: string, date: string, o?: GetOptions) =>
  getJson<DailyReport>(`${base(spaceId)}/daily-ops-reports/${id(date)}`, o);
