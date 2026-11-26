import { describe, expect, it } from "vitest";
import { BookingError, type BookingPolicy, type Reservation, type Slot } from "./api";
import { bookingsMessages } from "./messages";
import {
  addDays,
  bookableDays,
  cancelState,
  describeError,
  durationOptions,
  fieldIssues,
  spanParams,
  splitMine,
  validateClosure,
  validatePolicy,
  wallTime,
  worstLevel,
  zonedInstant,
  zoneDate,
} from "./model";

const LIMA = "America/Lima";
const policy: BookingPolicy = {
  slot_minutes: 60,
  min_minutes: 60,
  max_minutes: 120,
  max_advance_days: 7,
  max_active_per_user: 2,
  cancel_deadline_minutes: 120,
  no_show_release_minutes: 15,
  waitlist_enabled: false,
};

const slot = (h: number, status: Slot["status"] = "free", level?: Slot["expected_condition"]): Slot => ({
  starts_at: zonedInstant("2026-12-01", `${String(h).padStart(2, "0")}:00`, LIMA),
  ends_at: zonedInstant("2026-12-01", `${String(h + 1).padStart(2, "0")}:00`, LIMA),
  status,
  expected_condition: level,
});

const reserva = (inicio: string, fin: string, status: Reservation["status"] = "confirmed"): Reservation => ({
  reservation_id: inicio,
  space_id: "s1",
  status,
  starts_at: inicio,
  ends_at: fin,
  party_size: 2,
});

describe("fechas en la zona del espacio", () => {
  it("convierte una hora de pared de Lima al instante correcto", () => {
    expect(zonedInstant("2026-12-01", "08:00", LIMA)).toBe("2026-12-01T13:00:00.000Z");
    expect(wallTime("2026-12-01T13:00:00.000Z", LIMA)).toBe("08:00");
  });
  it("toma el día civil de la zona, no el de UTC", () => {
    expect(zoneDate(Date.parse("2026-12-02T03:00:00Z"), LIMA)).toBe("2026-12-01");
  });
  it("suma días cruzando fin de mes y ofrece los días que permite la política", () => {
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
    expect(bookableDays("2026-12-01", 2)).toEqual(["2026-12-01", "2026-12-02", "2026-12-03"]);
    expect(bookableDays("2026-12-01", 0)).toEqual(["2026-12-01"]);
    expect(bookableDays("2026-12-01", 60)).toHaveLength(15);
  });
});

describe("duraciones válidas por política", () => {
  it("ofrece solo bloques contiguos libres entre la mínima y la máxima", () => {
    const franjas = [slot(8), slot(9), slot(10), slot(11, "reserved")];
    expect(durationOptions(franjas, 0, policy)).toEqual([1, 2]);
    expect(durationOptions(franjas, 2, policy)).toEqual([1]);
    expect(durationOptions(franjas, 3, policy)).toEqual([]);
  });
  it("no ofrece nada si el bloque libre no alcanza la mínima", () => {
    const larga = { ...policy, min_minutes: 120 };
    expect(durationOptions([slot(8), slot(9, "closed")], 0, larga)).toEqual([]);
  });
  it("corta en un hueco entre franjas aunque ambas estén libres", () => {
    expect(durationOptions([slot(8), slot(10)], 0, policy)).toEqual([1]);
  });
  it("elige el nivel esperado más exigente del tramo", () => {
    const franjas = [
      slot(8, "free", { level: "low", basis: "hourly_profile" }),
      slot(9, "free", { level: "high", basis: "hourly_profile" }),
      slot(10, "free", { level: null, basis: "insufficient_data" }),
    ];
    expect(worstLevel(franjas, 0, 2)).toBe("high");
    expect(worstLevel(franjas, 2, 1)).toBeNull();
  });
});

describe("cancelación con plazo", () => {
  const inicio = Date.parse("2026-12-01T15:00:00Z");
  const r = reserva("2026-12-01T15:00:00Z", "2026-12-01T16:00:00Z");
  it("la persona cancela antes del plazo y no después", () => {
    expect(cancelState(r, inicio - 3 * 3_600_000, 120, false)).toEqual({ allowed: true });
    expect(cancelState(r, inicio - 60 * 60_000, 120, false)).toEqual({
      allowed: false,
      reason: "bookings.cancel.deadlinePassed",
    });
  });
  it("el personal cancela mientras siga vigente; nadie cancela una terminada o no confirmada", () => {
    expect(cancelState(r, inicio - 60_000, 120, true).allowed).toBe(true);
    expect(cancelState(r, inicio + 2 * 3_600_000, 120, true).allowed).toBe(false);
    expect(cancelState({ ...r, status: "cancelled" }, inicio - 9e6, 0, true).allowed).toBe(false);
  });
  it("separa próximas (por fecha) del historial (más reciente primero)", () => {
    const a = reserva("2026-12-03T15:00:00Z", "2026-12-03T16:00:00Z");
    const b = reserva("2026-12-02T15:00:00Z", "2026-12-02T16:00:00Z");
    const c = reserva("2026-11-20T15:00:00Z", "2026-11-20T16:00:00Z", "completed");
    const d = reserva("2026-11-25T15:00:00Z", "2026-11-25T16:00:00Z", "cancelled");
    const { upcoming, past } = splitMine([a, c, b, d], Date.parse("2026-12-01T00:00:00Z"));
    expect(upcoming.map((x) => x.reservation_id)).toEqual([b.reservation_id, a.reservation_id]);
    expect(past.map((x) => x.reservation_id)).toEqual([d.reservation_id, c.reservation_id]);
  });
});

describe("rechazos del servidor", () => {
  const err = (status: number, code?: string) => new BookingError(status, { code, title: "texto del servidor" });
  it("traduce cada código a un texto del catálogo con los datos de la política", () => {
    expect(describeError(err(409, "slot_taken"))).toEqual({ key: "bookings.error.slotTaken" });
    expect(describeError(err(409, "policy_max_active"), policy)).toEqual({
      key: "bookings.error.maxActiveN",
      params: { n: 2 },
    });
    expect(describeError(err(400, "party_size_invalid"), policy, 12)).toEqual({
      key: "bookings.error.partySizeN",
      params: { n: 12 },
    });
    expect(describeError(err(409, "cancel_deadline_passed")).key).toBe("bookings.error.cancelDeadline");
  });
  it("cae a un texto por estado y nunca al texto crudo", () => {
    expect(describeError(err(403)).key).toBe("bookings.error.forbidden");
    expect(describeError(err(500)).key).toBe("bookings.error.network");
    expect(describeError(new Error("x")).key).toBe("bookings.error.network");
  });
  it("cada clave que devuelve existe en el catálogo", () => {
    for (const code of ["slot_taken", "outside_hours", "policy_advance", "policy_duration", "x"]) {
      const { key } = describeError(err(409, code), policy);
      expect(bookingsMessages).toHaveProperty([key]);
    }
  });
  it("lee los campos señalados sin mostrarlos", () => {
    const e = new BookingError(400, { errors: [{ field: "min_minutes", message: "m" }] });
    expect([...fieldIssues(e)]).toEqual(["min_minutes"]);
  });
});

describe("validación en línea", () => {
  it("acepta la política vigente y marca múltiplos, rangos y orden", () => {
    expect(validatePolicy(policy)).toEqual({});
    expect(validatePolicy({ ...policy, min_minutes: 90 }).min_minutes?.key).toBe("bookings.policy.multiple");
    expect(validatePolicy({ ...policy, min_minutes: 180 }).max_minutes?.key).toBe("bookings.policy.minMax");
    expect(validatePolicy({ ...policy, max_advance_days: 400 }).max_advance_days?.key).toBe("bookings.policy.range");
    expect(validatePolicy({ ...policy, slot_minutes: Number.NaN }).slot_minutes?.key).toBe("bookings.policy.range");
  });
  it("exige un cierre completo, ordenado y futuro, con descripción", () => {
    const ahora = Date.parse("2026-12-01T12:00:00Z");
    const base = { date: "2026-12-02", from: "08:00", toDate: "2026-12-02", to: "10:00", description: "Malla" };
    expect(validateClosure(base, LIMA, ahora)).toEqual({});
    expect(validateClosure({ ...base, to: "" }, LIMA, ahora).range).toBe("bookings.closure.rangeMissing");
    expect(validateClosure({ ...base, to: "07:00" }, LIMA, ahora).range).toBe("bookings.closure.rangeOrder");
    expect(validateClosure({ ...base, date: "2026-11-01", toDate: "2026-11-01" }, LIMA, ahora).range).toBe(
      "bookings.closure.rangePast",
    );
    expect(validateClosure({ ...base, description: "  " }, LIMA, ahora).description).toBe(
      "bookings.closure.descriptionLength",
    );
  });
  it("escribe las duraciones de forma legible", () => {
    expect(spanParams(45)).toEqual({ key: "bookings.span.min", params: { m: 45 } });
    expect(spanParams(120)).toEqual({ key: "bookings.span.h", params: { h: 2 } });
    expect(spanParams(90)).toEqual({ key: "bookings.span.hm", params: { h: 1, m: 30 } });
  });
});
