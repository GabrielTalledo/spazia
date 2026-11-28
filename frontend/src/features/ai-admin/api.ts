// Lecturas y escrituras del panel de IA del administrador con los tipos generados de contracts/openapi (FE-116, RF-17).
// Solo metadatos: ninguna respuesta trae texto de preguntas, respuestas ni resultados (R9). Las escrituras piden segundo factor (D-09).
import { getJson, withQuery, type GetOptions } from "../../api/http";
import type { components, operations } from "../../api/schema";
import { sendJson } from "../identity/http";

type Schemas = components["schemas"];
export type AiUsageSummary = Schemas["AiUsageSummary"];
export type AiUsageBucket = Schemas["AiUsageBucket"];
export type AiCallPage = Schemas["AiCallPage"];
export type AiCall = AiCallPage["items"][number];
export type AiBlockPage = Schemas["AiBlockPage"];
export type AiBlock = AiBlockPage["items"][number];
export type AssistantSettings = Schemas["AssistantSettings"];
export type FeatureSwitch = Schemas["FeatureSwitch"];
export type GroupBy = NonNullable<operations["getAiUsage"]["parameters"]["query"]["group_by"]>;
export type CallFeature = NonNullable<NonNullable<operations["listAiCalls"]["parameters"]["query"]>["feature"]>;
export type CallStatus = NonNullable<NonNullable<operations["listAiCalls"]["parameters"]["query"]>["status"]>;
export type BlockLayer = NonNullable<NonNullable<operations["listAiBlocks"]["parameters"]["query"]>["layer"]>;
export type SwitchKey = FeatureSwitch["switch_key"];

export const PAGE = 25;

export const getUsage = (from: string, to: string, groupBy: GroupBy, o?: GetOptions) =>
  getJson<AiUsageSummary>(withQuery("/api/v1/assistant/usage", { from, to, group_by: groupBy }), o);

export const listCalls = (
  q: { from: string; to: string; feature?: CallFeature; status?: CallStatus; cursor?: string },
  o?: GetOptions,
) => getJson<AiCallPage>(withQuery("/api/v1/assistant/calls", { ...q, limit: PAGE }), o);

export const listBlocks = (q: { from: string; to: string; layer?: BlockLayer; cursor?: string }, o?: GetOptions) =>
  getJson<AiBlockPage>(withQuery("/api/v1/assistant/blocks", { ...q, limit: PAGE }), o);

export const getSettings = (o?: GetOptions) => getJson<AssistantSettings>("/api/v1/assistant/settings", o);
export const saveSettings = (body: AssistantSettings) =>
  sendJson<AssistantSettings>("PUT", "/api/v1/assistant/settings", body);

export const listSwitches = (o?: GetOptions) => getJson<{ items: FeatureSwitch[] }>("/api/v1/feature-switches", o);
export const saveSwitch = (key: SwitchKey, enabled: boolean) =>
  sendJson<FeatureSwitch>("PUT", `/api/v1/feature-switches/${encodeURIComponent(key)}`, { enabled });
