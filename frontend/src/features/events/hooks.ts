// Ganchos de eventos: calendario y eventos del espacio, inscripciones propias y asistencia. Cada escritura invalida los
// eventos y las reservas, porque un evento o un cupo cambian también las franjas.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { catalogClass, currentClass } from "../../api/queries";
import {
  cancelRegistration,
  createEvent,
  getAttendance,
  getCalendar,
  listEvents,
  listMyRegistrations,
  listRegistrations,
  register,
  updateEvent,
  type SpaceEvent,
} from "./api";

export const ekeys = {
  calendar: (spaceId: string, from: string, to: string) => ["events", spaceId, "calendar", from, to] as const,
  list: (spaceId: string, from: string, to: string) => ["events", spaceId, "list", from, to] as const,
  registrants: (spaceId: string, eventId: string) => ["events", spaceId, "registrants", eventId] as const,
  attendance: (spaceId: string, eventId: string) => ["events", spaceId, "attendance", eventId] as const,
  mine: ["events", "mine"] as const,
};

export function useCalendar(spaceId: string, from: string, to: string) {
  return useQuery({
    queryKey: ekeys.calendar(spaceId, from, to),
    queryFn: ({ signal }) => getCalendar(spaceId, from, to, { signal }),
    enabled: Boolean(spaceId),
    ...currentClass,
    // Al cambiar de periodo se mantiene lo anterior hasta que llega lo nuevo: el calendario no parpadea.
    placeholderData: (previo) => previo,
  });
}

export function useEvents(spaceId: string, from: string, to: string) {
  return useQuery({
    queryKey: ekeys.list(spaceId, from, to),
    queryFn: ({ signal }) => listEvents(spaceId, from, to, { signal }),
    enabled: Boolean(spaceId),
    ...currentClass,
    placeholderData: (previo) => previo,
  });
}

export function useMyRegistrations() {
  return useQuery({
    queryKey: ekeys.mine,
    queryFn: ({ signal }) => listMyRegistrations({ signal }),
    ...currentClass,
    staleTime: 0,
  });
}

export function useRegistrants(spaceId: string, eventId: string, enabled: boolean) {
  return useQuery({
    queryKey: ekeys.registrants(spaceId, eventId),
    queryFn: ({ signal }) => listRegistrations(spaceId, eventId, { signal }),
    enabled,
    ...currentClass,
  });
}

export function useAttendance(spaceId: string, eventId: string, enabled: boolean) {
  return useQuery({
    queryKey: ekeys.attendance(spaceId, eventId),
    queryFn: ({ signal }) => getAttendance(spaceId, eventId, { signal }),
    enabled,
    ...catalogClass,
    retry: false,
  });
}

function useRefresh() {
  const qc = useQueryClient();
  return () =>
    Promise.all([qc.invalidateQueries({ queryKey: ["events"] }), qc.invalidateQueries({ queryKey: ["bookings"] })]);
}

export function useRegister(spaceId: string) {
  const refrescar = useRefresh();
  return useMutation({ mutationFn: (eventId: string) => register(spaceId, eventId), onSettled: refrescar });
}

export function useCancelRegistration(spaceId: string) {
  const refrescar = useRefresh();
  return useMutation({
    mutationFn: ({ eventId, registrationId }: { eventId: string; registrationId: string }) =>
      cancelRegistration(spaceId, eventId, registrationId),
    onSettled: refrescar,
  });
}

export function useSaveEvent(spaceId: string) {
  const refrescar = useRefresh();
  return useMutation({
    mutationFn: ({ eventId, body }: { eventId?: string; body: SpaceEvent }) =>
      eventId ? updateEvent(spaceId, eventId, body) : createEvent(spaceId, body),
    onSettled: refrescar,
  });
}
