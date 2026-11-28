// Lecturas y escrituras del asistente con los tipos generados de contracts/openapi (RF-17, FE-74, FE-84, FE-85).
// El envío de mensajes responde en flujo y vive en `stream.ts`; las consultas guiadas no usan el modelo (SPEC-019 R9).
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";
import type { components, operations } from "../../api/schema";

type Schemas = components["schemas"];
export type Conversation = Schemas["Conversation"];
export type ChatMessage = Schemas["ChatMessage"];
export type ChatRequest = Schemas["ChatMessageRequest"];
export type ToolResult = Schemas["ToolResult"];
export type ChartSpec = Schemas["ChartSpec"];
export type Quota = Schemas["AssistantQuota"];
export type QuotaReason = NonNullable<Quota["reason"]>;
export type Done = Schemas["AssistantDone"];
export type Problem = Schemas["Problem"];
export type GuidedQuery = Schemas["GuidedQuery"];
export type GuidedRun = Schemas["GuidedQueryRun"];
export type GuidedParam = GuidedQuery["params"][number]["name"];
export type GuidedResult = operations["runGuidedQuery"]["responses"][200]["content"]["application/json"];
type ConversationPage = operations["listConversations"]["responses"][200]["content"]["application/json"];
type GuidedList = operations["listGuidedQueries"]["responses"][200]["content"]["application/json"];

export const PAGE_SIZE = 20;
const base = "/api/v1/assistant";
export const conversationUrl = (id: string) => `${base}/conversations/${encodeURIComponent(id)}`;

export const getQuota = (spaceId: string, o?: GetOptions) =>
  getJson<Quota>(withQuery(`${base}/quota`, { space_id: spaceId || undefined }), o);
export const listConversations = (cursor?: string, o?: GetOptions) =>
  getJson<ConversationPage>(withQuery(`${base}/conversations`, { limit: PAGE_SIZE, cursor }), o);
export const getConversation = (id: string, o?: GetOptions) => getJson<Conversation>(conversationUrl(id), o);
export const createConversation = (spaceId: string) =>
  sendJson<Conversation>("POST", `${base}/conversations`, { space_id: spaceId || null });
export const deleteConversation = (id: string) => sendJson<void>("DELETE", conversationUrl(id));
export const listGuidedQueries = (o?: GetOptions) => getJson<GuidedList>(`${base}/guided-queries`, o);
export const runGuidedQuery = (key: string, body: GuidedRun) =>
  sendJson<GuidedResult>("POST", `${base}/guided-queries/${encodeURIComponent(key)}`, body);
