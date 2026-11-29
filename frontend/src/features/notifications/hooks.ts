// Ganchos de las notificaciones: bandeja paginada por cursor con lectura individual y masiva optimistas (FE-36),
// preferencias y consentimiento (FE-30), presupuesto de correo (D-17) y reglas de destinatarios del espacio (FE-108).
import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from "@tanstack/react-query";
import { catalogClass } from "../../api/queries";
import {
  createRecipientRule,
  getEmailBudget,
  getSettings,
  listConsents,
  listNotifications,
  listPeople,
  listRecipientRules,
  markAllRead,
  markRead,
  putSettings,
  updateRecipientRule,
  type Notification,
  type NotificationSettingsWrite,
  type RecipientRule,
} from "./api";
import { withRead } from "./unread";

export const nkeys = {
  inbox: ["notifications", "inbox"] as const,
  list: (unread: boolean) => ["notifications", "inbox", unread ? "unread" : "all"] as const,
  settings: ["notifications", "settings"] as const,
  consents: ["notifications", "consents"] as const,
  budget: ["notifications", "budget"] as const,
  rules: (spaceId: string) => ["notifications", "rules", spaceId] as const,
  people: ["notifications", "people"] as const,
};

type Page = { items: Notification[]; next_cursor: string | null };
const MIN = 60_000;

export const useInbox = (unread: boolean) =>
  useInfiniteQuery({
    queryKey: nkeys.list(unread),
    queryFn: ({ pageParam, signal }) => listNotifications(unread, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima: Page) => ultima.next_cursor ?? undefined,
    staleTime: 30_000,
    gcTime: 10 * MIN,
  });

/** Aplica la lectura en todas las bandejas en caché para que el cambio se vea al instante. */
function writeRead(qc: QueryClient, at: string, ids?: ReadonlySet<string>) {
  qc.setQueriesData<InfiniteData<Page>>({ queryKey: nkeys.inbox }, (datos) =>
    datos ? { ...datos, pages: datos.pages.map((p) => ({ ...p, items: withRead(p.items, at, ids) })) } : datos,
  );
}

export function useMarkRead() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (id: string) => markRead(id),
    onMutate: (id) => writeRead(qc, new Date().toISOString(), new Set([id])),
    onError: () => void qc.invalidateQueries({ queryKey: nkeys.inbox }),
  });
}

export function useMarkAllRead() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (before: string) => markAllRead({ before }),
    onMutate: (before) => writeRead(qc, before),
    onError: () => void qc.invalidateQueries({ queryKey: nkeys.inbox }),
    onSettled: () => void qc.invalidateQueries({ queryKey: nkeys.list(true) }),
  });
}

export const useSettings = () =>
  useQuery({ queryKey: nkeys.settings, queryFn: ({ signal }) => getSettings({ signal }), ...catalogClass });

export const useConsents = (enabled: boolean) =>
  useQuery({
    queryKey: nkeys.consents,
    queryFn: ({ signal }) => listConsents({ signal }),
    enabled,
    ...catalogClass,
  });

export function useSaveSettings() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: NotificationSettingsWrite) => putSettings(body),
    onSuccess: (s) => {
      qc.setQueryData(nkeys.settings, s);
      void qc.invalidateQueries({ queryKey: nkeys.consents });
    },
  });
}

export const useEmailBudget = (enabled: boolean) =>
  useQuery({
    queryKey: nkeys.budget,
    queryFn: ({ signal }) => getEmailBudget({ signal }),
    enabled,
    staleTime: MIN,
  });

export const useRecipientRules = (spaceId: string) =>
  useQuery({
    queryKey: nkeys.rules(spaceId),
    queryFn: ({ signal }) => listRecipientRules(spaceId, { signal }),
    enabled: Boolean(spaceId),
    ...catalogClass,
  });

export const usePeople = (enabled: boolean) =>
  useQuery({ queryKey: nkeys.people, queryFn: ({ signal }) => listPeople({ signal }), enabled, ...catalogClass });

export function useSaveRule(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (rule: RecipientRule) =>
      rule.recipient_rule_id
        ? updateRecipientRule(spaceId, rule.recipient_rule_id, rule)
        : createRecipientRule(spaceId, rule),
    onSuccess: (guardada) =>
      qc.setQueryData<RecipientRule[]>(nkeys.rules(spaceId), (lista = []) => {
        const i = lista.findIndex((r) => r.recipient_rule_id === guardada.recipient_rule_id);
        return i < 0 ? [...lista, guardada] : lista.map((r, j) => (j === i ? guardada : r));
      }),
  });
}
