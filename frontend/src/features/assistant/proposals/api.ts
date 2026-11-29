// Acciones propuestas por el asistente con los tipos generados de contracts/openapi (DLT-047, RF-17). Confirmar y
// descartar no llevan cuerpo: el servidor ejecuta exactamente lo que guardó, nunca lo que diga la pantalla.
import { getJson, sendJson, withQuery, type GetOptions } from "../../../api/http";
import type { components } from "../../../api/schema";

type Schemas = components["schemas"];
export type ProposedAction = Schemas["ProposedAction"];
export type ProposedActionOutcome = Schemas["ProposedActionOutcome"];
export type ProposedActionPage = Schemas["ProposedActionPage"];

const BASE = "/api/v1/assistant/proposed-actions";
const one = (id: string) => `${BASE}/${encodeURIComponent(id)}`;

export const listProposals = (params: { status?: string; cursor?: string }, o?: GetOptions) =>
  getJson<ProposedActionPage>(withQuery(BASE, { ...params, limit: 20 }), o);
export const getProposal = (id: string, o?: GetOptions) => getJson<ProposedAction>(one(id), o);
export const confirmProposal = (id: string) => sendJson<ProposedActionOutcome>("POST", `${one(id)}/confirm`);
export const rejectProposal = (id: string) => sendJson<ProposedAction>("POST", `${one(id)}/reject`);
