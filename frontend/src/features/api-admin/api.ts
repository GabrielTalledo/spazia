// Lecturas y escrituras de claves de la API pública y de webhooks con los tipos generados de contracts/openapi (RF-22, ADR-0021).
// La clave y el secreto que devuelven crear y rotar viven solo en el estado del diálogo que los muestra: nunca en la caché.
import { getJson, withQuery, type GetOptions } from "../../api/http";
import type { components, operations } from "../../api/schema";
import { sendJson } from "../identity/http";

type Schemas = components["schemas"];
export type ApiClient = Schemas["ApiClient"];
export type ApiClientCreated = Schemas["ApiClientCreated"];
export type ApiClientUsage = Schemas["ApiClientUsage"];
export type Scope = ApiClient["scopes"][number];
export type Webhook = Schemas["Webhook"];
export type WebhookCreated = Schemas["WebhookCreated"];
export type WebhookDelivery = Schemas["WebhookDelivery"];
export type EventType = Schemas["WebhookEventType"];
export type DeliveryPage = operations["listWebhookDeliveries"]["responses"][200]["content"]["application/json"];

const CLIENTS = "/api/v1/api-clients";
const clientUrl = (id: string) => `${CLIENTS}/${encodeURIComponent(id)}`;
const hooksUrl = (space: string) => `/api/v1/spaces/${encodeURIComponent(space)}/webhooks`;
const hookUrl = (space: string, id: string) => `${hooksUrl(space)}/${encodeURIComponent(id)}`;

export const listClients = (o?: GetOptions) => getJson<ApiClient[]>(CLIENTS, o);
export const createClient = (body: ApiClient) => sendJson<ApiClientCreated>("POST", CLIENTS, body);
export const revokeClient = (id: string) => sendJson<ApiClient>("POST", `${clientUrl(id)}/revoke`);
export const getUsage = (id: string, o?: GetOptions) => getJson<ApiClientUsage>(`${clientUrl(id)}/usage`, o);

export const listWebhooks = (space: string, o?: GetOptions) => getJson<Webhook[]>(hooksUrl(space), o);
export const createWebhook = (space: string, body: Webhook) => sendJson<WebhookCreated>("POST", hooksUrl(space), body);
export const updateWebhook = (space: string, id: string, body: Webhook) =>
  sendJson<Webhook>("PATCH", hookUrl(space, id), body);
export const deleteWebhook = (space: string, id: string) => sendJson<void>("DELETE", hookUrl(space, id));
export const rotateSecret = (space: string, id: string) =>
  sendJson<WebhookCreated>("POST", `${hookUrl(space, id)}/rotate-secret`);
export const pingWebhook = (space: string, id: string) =>
  sendJson<WebhookDelivery>("POST", `${hookUrl(space, id)}/test`);
export const listDeliveries = (space: string, id: string, cursor?: string, o?: GetOptions) =>
  getJson<DeliveryPage>(withQuery(`${hookUrl(space, id)}/deliveries`, { limit: 50, cursor }), o);
export const redeliver = (space: string, id: string, delivery: string) =>
  sendJson<WebhookDelivery>("POST", `${hookUrl(space, id)}/deliveries/${encodeURIComponent(delivery)}/redeliver`);
