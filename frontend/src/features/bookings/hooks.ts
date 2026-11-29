// Ganchos de reservas: el espacio activo sale de la URL (`?space=`), la disponibilidad se relee al volver a la pestaña
// y cada escritura invalida las lecturas del espacio para que la franja liberada u ocupada se vea al instante (FE-03).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { useSearchParams } from "react-router";
import { catalogClass, currentClass } from "../../api/queries";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import {
  cancelClosure,
  cancelReservation,
  checkIn,
  createClosure,
  createReservation,
  getAvailability,
  getPolicy,
  getSpaceDetail,
  listClosures,
  listMine,
  listSpaceReservations,
  putPolicy,
  type BookingPolicy,
  type Closure,
  type ReservationCreate,
} from "./api";
import { addDays, DAY_MS, zonedInstant } from "./model";

/** Zona por omisión si el espacio aún no la declara (el sistema opera en Perú, D-25). */
export const DEFAULT_TZ = "America/Lima";

export const bkeys = {
  all: (spaceId: string) => ["bookings", spaceId] as const,
  detail: (spaceId: string) => ["bookings", spaceId, "detail"] as const,
  policy: (spaceId: string) => ["bookings", spaceId, "policy"] as const,
  availability: (spaceId: string, date: string) => ["bookings", spaceId, "availability", date] as const,
  closures: (spaceId: string, from: string, to: string) => ["bookings", spaceId, "closures", from, to] as const,
  space: (spaceId: string, date: string) => ["bookings", spaceId, "reservations", date] as const,
  mine: ["bookings", "mine"] as const,
};

/** Reloj de baja frecuencia: decide qué franjas ya pasaron y qué reservas siguen a tiempo de cancelarse. */
export function useNow(periodoMs = 30_000): number {
  const [ahora, setAhora] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setAhora(Date.now()), periodoMs);
    return () => clearInterval(id);
  }, [periodoMs]);
  return ahora;
}

/** Espacio activo: el de `?space=` (slug) o el primero disponible para la persona. */
export function useBookingSpace() {
  const { espacios, status, refetch } = useSpaces();
  const [params] = useSearchParams();
  const slug = params.get(SPACE_PARAM);
  const activo = espacios.find((e) => e.slug === slug) ?? espacios[0] ?? null;
  const detalle = useQuery({
    queryKey: bkeys.detail(activo?.space_id ?? ""),
    queryFn: ({ signal }) => getSpaceDetail(activo!.space_id, { signal }),
    enabled: Boolean(activo),
    ...catalogClass,
  });
  return {
    space: activo,
    status,
    refetch,
    capacity: detalle.data?.capacity,
    tz: detalle.data?.timezone || DEFAULT_TZ,
    detailReady: !activo || detalle.status !== "pending",
  };
}

export function usePolicy(spaceId: string) {
  return useQuery({
    queryKey: bkeys.policy(spaceId),
    queryFn: ({ signal }) => getPolicy(spaceId, { signal }),
    enabled: Boolean(spaceId),
    ...catalogClass,
  });
}

export function useAvailability(spaceId: string, date: string) {
  return useQuery({
    queryKey: bkeys.availability(spaceId, date),
    queryFn: ({ signal }) => getAvailability(spaceId, date, { signal }),
    ...currentClass,
    staleTime: 0,
    refetchOnWindowFocus: true,
    refetchInterval: 60_000,
  });
}

/** Cierres que tocan un rango de días civiles de la zona del espacio. */
export function useClosures(spaceId: string, desde: string, dias: number, tz: string) {
  const from = zonedInstant(desde, "00:00", tz);
  const to = zonedInstant(addDays(desde, dias), "00:00", tz);
  return useQuery({
    queryKey: bkeys.closures(spaceId, from, to),
    queryFn: ({ signal }) => listClosures(spaceId, from, to, { signal }),
    ...currentClass,
  });
}

/** Mis reservas desde hace 30 días: próximas e historial reciente. */
export function useMine() {
  const [desde] = useState(() => new Date(Date.now() - 30 * DAY_MS).toISOString());
  return useQuery({
    queryKey: bkeys.mine,
    queryFn: ({ signal }) => listMine(desde, { signal }),
    ...currentClass,
    staleTime: 0,
  });
}

export function useSpaceReservations(spaceId: string, date: string, tz: string, enabled = true) {
  return useQuery({
    queryKey: bkeys.space(spaceId, date),
    queryFn: ({ signal }) =>
      listSpaceReservations(spaceId, zonedInstant(date, "00:00", tz), zonedInstant(addDays(date, 1), "00:00", tz), {
        signal,
      }),
    enabled,
    ...currentClass,
    staleTime: 0,
  });
}

/** Invalida todo lo del espacio y la lista personal: lo que cambió en una franja cambia en todas las vistas. */
function useRefresh(spaceId: string) {
  const qc = useQueryClient();
  return () =>
    Promise.all([
      qc.invalidateQueries({ queryKey: bkeys.all(spaceId) }),
      qc.invalidateQueries({ queryKey: bkeys.mine }),
    ]);
}

export function useCreateReservation(spaceId: string) {
  const refrescar = useRefresh(spaceId);
  return useMutation({
    mutationFn: (body: ReservationCreate) => createReservation(spaceId, body),
    onSettled: refrescar,
  });
}

export function useCancelReservation() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ spaceId, reservationId }: { spaceId: string; reservationId: string }) =>
      cancelReservation(spaceId, reservationId),
    onSettled: (_d, _e, v) =>
      Promise.all([
        qc.invalidateQueries({ queryKey: bkeys.all(v.spaceId) }),
        qc.invalidateQueries({ queryKey: bkeys.mine }),
      ]),
  });
}

export function useCheckIn() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ spaceId, reservationId }: { spaceId: string; reservationId: string }) =>
      checkIn(spaceId, reservationId),
    onSettled: (_d, _e, v) => qc.invalidateQueries({ queryKey: bkeys.all(v.spaceId) }),
  });
}

export function useSavePolicy(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: BookingPolicy) => putPolicy(spaceId, body),
    onSuccess: (guardada) => qc.setQueryData(bkeys.policy(spaceId), guardada),
    onSettled: () => qc.invalidateQueries({ queryKey: bkeys.all(spaceId) }),
  });
}

export function useCreateClosure(spaceId: string) {
  const refrescar = useRefresh(spaceId);
  return useMutation({
    mutationFn: (body: Closure) => createClosure(spaceId, body),
    onSettled: refrescar,
  });
}

export function useCancelClosure(spaceId: string) {
  const refrescar = useRefresh(spaceId);
  return useMutation({
    mutationFn: (closureId: string) => cancelClosure(spaceId, closureId),
    onSettled: refrescar,
  });
}
