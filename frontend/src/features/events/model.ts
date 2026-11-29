// Reglas puras de eventos (FE-10, IND-18): cupos, qué puede hacer la persona con un evento, validación del formulario y
// lectura de la asistencia. El servidor decide; aquí se anticipa para no ofrecer lo que rechazaría.
import type { Key } from "../../i18n";
import type { Message } from "../bookings/model";
import type { WaitlistEntry } from "../bookings/waitlist";
import type { EventRegistration, SpaceEvent } from "./api";

/** Cupos en palabras; sin cupo definido no se inventa un número. */
export function seatsLabel(e: SpaceEvent): Message {
  if (typeof e.capacity !== "number") return { key: "events.seats.unlimited" };
  const quedan = e.seats_left ?? Math.max(0, e.capacity - (e.registered_count ?? 0));
  if (quedan <= 0) return { key: "events.seats.full" };
  return quedan === 1
    ? { key: "events.seats.one", params: { cap: e.capacity } }
    : { key: "events.seats.other", params: { n: quedan, cap: e.capacity } };
}

export const isFull = (e: SpaceEvent) => typeof e.capacity === "number" && e.seats_left === 0;

export type Standing =
  | { kind: "registered"; registration: EventRegistration; canCancel: boolean }
  | { kind: "offered"; entry: WaitlistEntry }
  | { kind: "waiting"; entry: WaitlistEntry }
  | { kind: "open" }
  | { kind: "full"; canWait: boolean }
  | { kind: "closed"; reason: Key };

/** Qué le toca a la persona con este evento, en orden de prioridad. */
export function standing(
  e: SpaceEvent,
  registrations: EventRegistration[],
  waitlist: WaitlistEntry[],
  waitlistEnabled: boolean,
  now: number,
): Standing {
  const empezo = Date.parse(e.starts_at) <= now;
  const mia = registrations.find((r) => r.event_id === e.event_id && r.status === "registered");
  if (mia) return { kind: "registered", registration: mia, canCancel: !empezo };
  if (empezo)
    return { kind: "closed", reason: Date.parse(e.ends_at) <= now ? "events.state.ended" : "events.state.started" };
  const espera = waitlist.find((w) => w.event_id === e.event_id && (w.status === "waiting" || w.status === "offered"));
  if (espera?.status === "offered") return { kind: "offered", entry: espera };
  if (espera) return { kind: "waiting", entry: espera };
  if (e.registration_open === false) return { kind: "closed", reason: "events.state.closed" };
  if (isFull(e)) return { kind: "full", canWait: waitlistEnabled };
  return { kind: "open" };
}

export interface EventDraft {
  title: string;
  description: string;
  day: string;
  from: string;
  to: string;
  isPublic: boolean;
  capacity: string;
  registrationOpen: boolean;
}

export type EventField = "title" | "day" | "to" | "capacity";

export function validateEvent(d: EventDraft): Partial<Record<EventField, Key>> {
  const out: Partial<Record<EventField, Key>> = {};
  if (!d.title.trim()) out.title = "events.form.titleRequired";
  if (!d.day) out.day = "events.form.dayRequired";
  if (!d.from || !d.to || d.to <= d.from) out.to = "events.form.endAfterStart";
  if (d.capacity.trim()) {
    const n = Number(d.capacity);
    if (!Number.isInteger(n) || n < 1 || n > 10_000) out.capacity = "events.form.capacityRange";
  }
  return out;
}
