// Lecturas y escrituras de las notificaciones con los tipos generados de contracts/openapi (FE-36, FE-30, FE-108, D-17, X-26).
// La bandeja y las preferencias son de la persona en sesión; las reglas de destinatarios, del espacio; el presupuesto, del admin.
import type { components, operations } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Notification = Schemas["Notification"];
export type SourceKind = Notification["source_kind"];
export type NotificationSettings = Schemas["NotificationSettings"];
export type NotificationSettingsWrite = Schemas["NotificationSettingsWrite"];
export type NotificationConsent = Schemas["NotificationConsent"];
export type Channel = NotificationSettings["preferred_channel"];
export type EmailBudget = Schemas["EmailBudget"];
export type RecipientRule = Schemas["RecipientRule"];
export type RuleStage = RecipientRule["stage"];
export type RuleSeverity = RecipientRule["min_severity"];
export type TargetRole = RecipientRule["target_role"];
export type UserAdmin = Schemas["UserAdmin"];
type NotificationPage = operations["listMyNotifications"]["responses"][200]["content"]["application/json"];
type ConsentPage = operations["listMyNotificationConsents"]["responses"][200]["content"]["application/json"];
type UserPage = operations["listUsers"]["responses"][200]["content"]["application/json"];
type BulkRead = Schemas["NotificationBulkRead"];

/** Tamaño de página de la bandeja: lo que cabe a la vista sin desplazar mucho; el resto llega con «Ver más». */
export const PAGE_SIZE = 50;

export const listNotifications = (unread: boolean, cursor: string | undefined, o?: GetOptions) =>
  getJson<NotificationPage>(
    withQuery("/api/v1/me/notifications", { limit: PAGE_SIZE, cursor, unread: unread ? "true" : undefined }),
    o,
  );
export const markRead = (id: string) =>
  sendJson<void>("POST", `/api/v1/me/notifications/${encodeURIComponent(id)}/read`);
export const markAllRead = (body: BulkRead) =>
  sendJson<{ updated: number }>("POST", "/api/v1/me/notifications/read-all", body);

export const getSettings = (o?: GetOptions) => getJson<NotificationSettings>("/api/v1/me/notification-settings", o);
export const putSettings = (body: NotificationSettingsWrite) =>
  sendJson<NotificationSettings>("PUT", "/api/v1/me/notification-settings", body);
export const listConsents = (o?: GetOptions) =>
  getJson<ConsentPage>(withQuery("/api/v1/me/notification-consents", { limit: 20 }), o);

export const getEmailBudget = (o?: GetOptions) => getJson<EmailBudget>("/api/v1/email-budget", o);

const rulesUrl = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}/recipient-rules`;
export const listRecipientRules = (spaceId: string, o?: GetOptions) => getJson<RecipientRule[]>(rulesUrl(spaceId), o);
export const createRecipientRule = (spaceId: string, rule: RecipientRule) =>
  sendJson<RecipientRule>("POST", rulesUrl(spaceId), rule);
export const updateRecipientRule = (spaceId: string, ruleId: string, rule: RecipientRule) =>
  sendJson<RecipientRule>("PATCH", `${rulesUrl(spaceId)}/${encodeURIComponent(ruleId)}`, rule);

/** Personas que pueden ser destinatarias concretas (solo el administrador las lista, FE-31 de la regla). */
export async function listPeople(o?: GetOptions): Promise<UserAdmin[]> {
  const todas: UserAdmin[] = [];
  let cursor: string | undefined;
  do {
    const pagina = await getJson<UserPage>(withQuery("/api/v1/users", { limit: 100, cursor }), o);
    todas.push(...pagina.items);
    cursor = pagina.next_cursor ?? undefined;
  } while (cursor && todas.length < 1000);
  return todas;
}
