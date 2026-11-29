// Eventos y calendario (FE-10, FE-11, IND-18): llamadas tipadas desde `contracts/openapi`. Los rechazos llegan como el
// mismo `BookingError` de las reservas para que se traduzcan con un solo catálogo.
import { getJson, withQuery, type GetOptions } from "../../api/http";
import type { components } from "../../api/schema";
import { allPages, base, send } from "../bookings/api";

type Schemas = components["schemas"];
export type SpaceEvent = Schemas["SpaceEvent"];
export type EventRegistration = Schemas["EventRegistration"];
export type EventAttendance = Schemas["EventAttendance"];
export type SpaceCalendar = Schemas["SpaceCalendar"];

const eventUrl = (spaceId: string, eventId: string) => `${base(spaceId)}/events/${encodeURIComponent(eventId)}`;

export const getCalendar = (spaceId: string, from: string, to: string, o?: GetOptions) =>
  getJson<SpaceCalendar>(withQuery(`${base(spaceId)}/calendar`, { from, to }), o);
export const listEvents = (spaceId: string, from: string, to: string, o?: GetOptions) =>
  getJson<SpaceEvent[]>(withQuery(`${base(spaceId)}/events`, { from, to }), o);
export const createEvent = (spaceId: string, body: SpaceEvent) =>
  send<SpaceEvent>("POST", `${base(spaceId)}/events`, body);
export const updateEvent = (spaceId: string, eventId: string, body: SpaceEvent) =>
  send<SpaceEvent>("PATCH", eventUrl(spaceId, eventId), body);
export const register = (spaceId: string, eventId: string) =>
  send<EventRegistration>("POST", `${eventUrl(spaceId, eventId)}/registrations`, {});
export const cancelRegistration = (spaceId: string, eventId: string, registrationId: string) =>
  send<EventRegistration>(
    "POST",
    `${eventUrl(spaceId, eventId)}/registrations/${encodeURIComponent(registrationId)}/cancel`,
  );
export const listRegistrations = (spaceId: string, eventId: string, o?: GetOptions) =>
  allPages<EventRegistration>(`${eventUrl(spaceId, eventId)}/registrations`, {}, o);
export const listMyRegistrations = (o?: GetOptions) =>
  allPages<EventRegistration>("/api/v1/me/event-registrations", {}, o);
export const getAttendance = (spaceId: string, eventId: string, o?: GetOptions) =>
  getJson<EventAttendance>(`${eventUrl(spaceId, eventId)}/attendance`, o);
/** Descarga de los eventos públicos y cierres del espacio en iCalendar (R20). */
export const eventsIcsUrl = (spaceId: string) => `${base(spaceId)}/events.ics`;
