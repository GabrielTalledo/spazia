// Ganchos de la vista «API y webhooks»: claves, uso por hora, webhooks del espacio y entregas paginadas, que solo se
// vuelven a pedir mientras alguna sigue en curso (sondeo acotado, OC-03).
import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { getUsage, listClients, listDeliveries, listWebhooks, type DeliveryPage } from "./api";
import { inFlight } from "./model";

export const DELIVERY_POLL_MS = 10_000;

export const ikeys = {
  clients: ["integration", "clients"] as const,
  usage: (id: string) => ["integration", "usage", id] as const,
  hooks: (space: string) => ["integration", "hooks", space] as const,
  deliveries: (space: string, id: string) => ["integration", "deliveries", space, id] as const,
};

export const useClients = () =>
  useQuery({ queryKey: ikeys.clients, queryFn: ({ signal }) => listClients({ signal }), staleTime: 15_000 });

export const useUsage = (id: string) =>
  useQuery({ queryKey: ikeys.usage(id), queryFn: ({ signal }) => getUsage(id, { signal }), staleTime: 60_000 });

export const useWebhooks = (space: string | undefined) =>
  useQuery({
    queryKey: ikeys.hooks(space ?? ""),
    queryFn: ({ signal }) => listWebhooks(space ?? "", { signal }),
    enabled: Boolean(space),
    staleTime: 15_000,
  });

export const useDeliveries = (space: string, id: string) =>
  useInfiniteQuery({
    queryKey: ikeys.deliveries(space, id),
    queryFn: ({ pageParam, signal }) => listDeliveries(space, id, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima: DeliveryPage) => ultima.next_cursor ?? undefined,
    staleTime: 5_000,
    refetchInterval: (q) => (q.state.data?.pages.some((p) => p.items.some(inFlight)) ? DELIVERY_POLL_MS : false),
  });
