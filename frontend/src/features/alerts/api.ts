// Lecturas y acciones de las alertas con los tipos generados de contracts/openapi (FE-43, FE-44, RF-12, X-26).
import type { components } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Alert = Schemas["Alert"];
export type AlertState = Alert["state"];
export type AlertSeverity = Alert["severity"];
export type AlertRule = Schemas["AlertRule"];
/** Cuerpo de alta o cambio de una regla: sin su identificador, que es de solo lectura. */
export type AlertRuleBody = Omit<AlertRule, "alert_rule_id">;
export type AlertSilence = Schemas["AlertSilence"];
export type AlertRuleSimulation = Schemas["AlertRuleSimulation"];
/** Filtro del servidor: un estado o `active` (todas las no cerradas); sin filtro, todas. */
export type StateFilter = AlertState | "active" | "all";

const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}`;
const alertUrl = (spaceId: string, alertId: string) => `${base(spaceId)}/alerts/${encodeURIComponent(alertId)}`;
type Page = { items: Alert[]; next_cursor: string | null };

/** Tope de alertas por consulta: la lista del operador es corta y el resto queda en el historial (AP-09). */
export const MAX_ALERTS = 300;

/** Sigue el cursor hasta agotarlo o llegar al tope. */
export async function listAlerts(spaceId: string, state: StateFilter, o?: GetOptions): Promise<Alert[]> {
  const todas: Alert[] = [];
  let cursor: string | undefined;
  do {
    const pagina = await getJson<Page>(
      withQuery(`${base(spaceId)}/alerts`, { state: state === "all" ? undefined : state, limit: 100, cursor }),
      o,
    );
    todas.push(...pagina.items);
    cursor = pagina.next_cursor ?? undefined;
  } while (cursor && todas.length < MAX_ALERTS);
  return todas;
}

export const getAlert = (spaceId: string, alertId: string, o?: GetOptions) =>
  getJson<Alert>(alertUrl(spaceId, alertId), o);
export const listAlertRules = (spaceId: string, o?: GetOptions) =>
  getJson<AlertRule[]>(`${base(spaceId)}/alert-rules`, o);

export const createAlertRule = (spaceId: string, body: AlertRuleBody) =>
  sendJson<AlertRule>("POST", `${base(spaceId)}/alert-rules`, body);
export const updateAlertRule = (spaceId: string, ruleId: string, body: AlertRuleBody) =>
  sendJson<AlertRule>("PATCH", `${base(spaceId)}/alert-rules/${encodeURIComponent(ruleId)}`, body);

/** Reproduce la regla sobre los últimos 7 días sin guardar nada (CAMBIO-019). */
export const simulateAlertRule = (spaceId: string, body: AlertRule) =>
  sendJson<AlertRuleSimulation>("POST", `${base(spaceId)}/alert-rules/simulate`, body);

export const acknowledgeAlert = (spaceId: string, alertId: string) =>
  sendJson<Alert>("POST", `${alertUrl(spaceId, alertId)}/ack`);
export const silenceAlert = (spaceId: string, alertId: string, body: AlertSilence) =>
  sendJson<Alert>("POST", `${alertUrl(spaceId, alertId)}/silence`, body);
export const closeAlert = (spaceId: string, alertId: string) =>
  sendJson<Alert>("POST", `${alertUrl(spaceId, alertId)}/close`);
