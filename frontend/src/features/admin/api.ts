// Administración de personas, dominios, correos y asignaciones (FE-83, D-09) con los tipos de contracts/openapi (X-26).
// Toda escritura es sensible: puede responder «totp_required» y la vista la reintenta tras validar el código.
import { getJson, withQuery } from "../../api/http";
import type { components, operations } from "../../api/schema";
import { sendJson } from "../identity/http";

export type UserAdmin = components["schemas"]["UserAdmin"];
export type AllowedDomain = components["schemas"]["AllowedDomain"];
export type AllowedEmail = components["schemas"]["AllowedEmail"];
type UserPage = operations["listUsers"]["responses"][200]["content"]["application/json"];
type Lista<T> = { items: T[] };

export const PAGE_SIZE = 50;

export const listUsers = (cursor?: string) =>
  getJson<UserPage>(withQuery("/api/v1/users", { limit: PAGE_SIZE, cursor }));
export const createUser = (u: Pick<UserAdmin, "email" | "display_name" | "role">) =>
  sendJson<UserAdmin>("POST", "/api/v1/users", u);
export const updateUser = (u: UserAdmin & { user_id: string }) =>
  sendJson<UserAdmin>("PATCH", `/api/v1/users/${encodeURIComponent(u.user_id)}`, {
    email: u.email,
    display_name: u.display_name,
    role: u.role,
    status: u.status,
  });
export const setAssignments = (userId: string, spaceIds: string[]) =>
  sendJson<components["schemas"]["SpaceAssignments"]>(
    "PUT",
    `/api/v1/users/${encodeURIComponent(userId)}/space-assignments`,
    { space_ids: spaceIds },
  );

export const listDomains = () => getJson<Lista<AllowedDomain>>("/api/v1/allowed-domains").then((r) => r.items);
export const addDomain = (domain: string) => sendJson<AllowedDomain>("POST", "/api/v1/allowed-domains", { domain });
export const removeDomain = (domain: string) =>
  sendJson<void>("DELETE", `/api/v1/allowed-domains/${encodeURIComponent(domain)}`);

export const listEmails = () => getJson<Lista<AllowedEmail>>("/api/v1/allowed-emails").then((r) => r.items);
export const addEmail = (email: string, note?: string) =>
  sendJson<AllowedEmail>("POST", "/api/v1/allowed-emails", { email, note: note || undefined });
export const removeEmail = (id: string) => sendJson<void>("DELETE", `/api/v1/allowed-emails/${encodeURIComponent(id)}`);

export const adminKeys = {
  users: ["admin", "users"] as const,
  domains: ["admin", "allowed-domains"] as const,
  emails: ["admin", "allowed-emails"] as const,
};
