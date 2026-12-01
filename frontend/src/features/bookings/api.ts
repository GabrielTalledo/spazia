// Lecturas y escrituras de reservas con los tipos generados de contracts/openapi (X-26, RF-10): disponibilidad, reservas, cierres y política.
import type { components } from "../../api/schema";
import { ApiError, getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type BookingPolicy = Schemas["BookingPolicy"];
export type Availability = Schemas["Availability"];
export type Slot = Schemas["Slot"];
export type SlotStatus = Slot["status"];
export type ExpectedCondition = Schemas["ExpectedCondition"];
export type SeverityLevel = Schemas["SeverityLevel"];
export type ConditionCode = Schemas["ConditionVariableCode"];
export type VariableCondition = Schemas["VariableCondition"];
export type CurrentCondition = Schemas["CurrentVariableCondition"];
export type HumidityCategory = Schemas["HumidityCategory"];
export type Reservation = Schemas["Reservation"];
export type ReservationStatus = Reservation["status"];
export type ReservationCreate = Schemas["ReservationCreate"];
export type Closure = Schemas["Closure"];
export type ClosureReason = Closure["reason"];
export type Space = Schemas["Space"];
export type Problem = Schemas["Problem"];

/** Rechazo del servidor con su problema RFC 9457; la interfaz traduce `code` con el catálogo, nunca muestra el texto crudo. */
export class BookingError extends ApiError {
  readonly problem: Partial<Problem>;
  constructor(status: number, problem: Partial<Problem>) {
    super(status);
    this.problem = problem;
  }
}

/** Escritura con sesión y `X-CSRF-Token` (sendJson); el rechazo llega como BookingError con su problema. */
export function send<T>(method: "POST" | "PUT" | "PATCH" | "DELETE", url: string, body?: unknown): Promise<T> {
  return sendJson<T>(method, url, body, (status, problem) => new BookingError(status, problem as Partial<Problem>));
}

export const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}`;
export type Page<T> = { items: T[]; next_cursor?: string | null };

/** Sigue el cursor hasta `tope` elementos; las listas de reservas son cortas por persona y por día. */
export async function allPages<T>(url: string, params: Record<string, string | undefined>, o?: GetOptions, tope = 300) {
  const todos: T[] = [];
  let cursor: string | undefined;
  do {
    const pagina = await getJson<Page<T>>(withQuery(url, { ...params, limit: 100, cursor }), o);
    todos.push(...pagina.items);
    cursor = pagina.next_cursor ?? undefined;
  } while (cursor && todos.length < tope);
  return todos;
}

export const getSpaceDetail = (spaceId: string, o?: GetOptions) => getJson<Space>(base(spaceId), o);
export const getPolicy = (spaceId: string, o?: GetOptions) =>
  getJson<BookingPolicy>(`${base(spaceId)}/booking-policy`, o);
export const getAvailability = (spaceId: string, date: string, o?: GetOptions) =>
  getJson<Availability>(withQuery(`${base(spaceId)}/availability`, { date }), o);
export const listClosures = (spaceId: string, from: string, to: string, o?: GetOptions) =>
  getJson<Closure[]>(withQuery(`${base(spaceId)}/closures`, { from, to }), o);
export const listMine = (from: string, o?: GetOptions) => allPages<Reservation>("/api/v1/me/reservations", { from }, o);
export const listSpaceReservations = (spaceId: string, from: string, to: string, o?: GetOptions) =>
  allPages<Reservation>(`${base(spaceId)}/reservations`, { from, to }, o);

export const createReservation = (spaceId: string, body: ReservationCreate) =>
  send<Reservation>("POST", `${base(spaceId)}/reservations`, body);
export const cancelReservation = (spaceId: string, reservationId: string) =>
  send<Reservation>("POST", `${base(spaceId)}/reservations/${encodeURIComponent(reservationId)}/cancel`);
export const putPolicy = (spaceId: string, body: BookingPolicy) =>
  send<BookingPolicy>("PUT", `${base(spaceId)}/booking-policy`, body);
export const createClosure = (spaceId: string, body: Closure) =>
  send<Closure>("POST", `${base(spaceId)}/closures`, body);
export const cancelClosure = (spaceId: string, closureId: string) =>
  send<void>("DELETE", `${base(spaceId)}/closures/${encodeURIComponent(closureId)}`);
export const checkIn = (spaceId: string, reservationId: string) =>
  send<Reservation>("POST", `${base(spaceId)}/reservations/${encodeURIComponent(reservationId)}/check-in`);
/** Descarga de «mis reservas» en iCalendar (FE-11): enlace directo con la cookie de sesión. */
export const MY_RESERVATIONS_ICS = "/api/v1/me/reservations.ics";
