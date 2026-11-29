// Lista de espera (FE-05): llamadas y ganchos. Aceptar crea la reserva o la inscripción por la vía normal del servidor.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { currentClass } from "../../api/queries";
import type { components } from "../../api/schema";
import { allPages, base, send } from "./api";

export type WaitlistEntry = components["schemas"]["WaitlistEntry"];
export type WaitlistJoin = components["schemas"]["WaitlistJoin"];

export const WAITLIST_KEY = ["bookings", "waitlist"] as const;

const entryUrl = (spaceId: string, entryId: string, action: "accept" | "leave") =>
  `${base(spaceId)}/waitlist/${encodeURIComponent(entryId)}/${action}`;

export function useMyWaitlist() {
  return useQuery({
    queryKey: WAITLIST_KEY,
    queryFn: ({ signal }) => allPages<WaitlistEntry>("/api/v1/me/waitlist", {}, { signal }),
    ...currentClass,
    staleTime: 0,
    // Una oferta tiene vencimiento: se relee cada medio minuto para mostrarla a tiempo.
    refetchInterval: 30_000,
  });
}

/** Lo que cambia en la lista de espera cambia también reservas, franjas y cupos de eventos. */
function useRefreshAll() {
  const qc = useQueryClient();
  return () =>
    Promise.all([qc.invalidateQueries({ queryKey: ["bookings"] }), qc.invalidateQueries({ queryKey: ["events"] })]);
}

export function useJoinWaitlist() {
  const refrescar = useRefreshAll();
  return useMutation({
    mutationFn: ({ spaceId, body }: { spaceId: string; body: WaitlistJoin }) =>
      send<WaitlistEntry>("POST", `${base(spaceId)}/waitlist`, body),
    onSettled: refrescar,
  });
}

export function useWaitlistAction() {
  const refrescar = useRefreshAll();
  return useMutation({
    mutationFn: ({ entry, action }: { entry: WaitlistEntry; action: "accept" | "leave" }) =>
      send<WaitlistEntry>("POST", entryUrl(entry.space_id, entry.waitlist_entry_id, action)),
    onSettled: refrescar,
  });
}

/** Oferta vigente: ofrecida y sin vencer. */
export const isLiveOffer = (e: WaitlistEntry, now: number) =>
  e.status === "offered" && (!e.offer_expires_at || Date.parse(e.offer_expires_at) > now);

/** Entradas que aún importan: las ofertas primero, luego las que esperan. */
export function activeEntries(list: WaitlistEntry[], now: number): WaitlistEntry[] {
  const vivas = list.filter((e) => isLiveOffer(e, now) || e.status === "waiting");
  return vivas.sort((a, b) => Number(b.status === "offered") - Number(a.status === "offered"));
}

/** Minutos completos que faltan para el vencimiento (0 si falta menos de uno). */
export const minutesLeft = (iso: string, now: number) => Math.max(0, Math.floor((Date.parse(iso) - now) / 60_000));
