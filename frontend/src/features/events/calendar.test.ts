// Calendario (IND-18, R21): rango pedido al servidor, navegación, tramos por día y columnas de lo superpuesto; cupos,
// estado de la persona frente a un evento (FE-10, FE-05) y validación del formulario.
import { describe, expect, it } from "vitest";
import type { WaitlistEntry } from "../bookings/waitlist";
import type { EventRegistration, SpaceEvent } from "./api";
import {
  addMonths,
  gridBounds,
  lanes,
  navigate,
  periodRange,
  summarize,
  toItems,
  visibleDays,
  visibleRange,
  type CalItem,
} from "./calendar";
import { dayOffset, monthShort, segmentOnDay } from "./schedule";
import { isFull, seatsLabel, standing, validateEvent, type EventDraft } from "./model";

const TZ = "America/Lima";
const ms = (iso: string) => Date.parse(iso);

describe("rango visible", () => {
  it("el mes dibuja solo las semanas de lunes a domingo que lo tocan, sin pasar de 62 días", () => {
    const dias = visibleDays("month", "2026-12-15");
    expect(dias).toHaveLength(35);
    expect(dias[0]).toBe("2026-11-30");
    const { from, to } = visibleRange("month", "2026-12-15", TZ);
    expect((ms(to) - ms(from)) / 86_400_000).toBe(35);
    expect(from).toBe("2026-11-30T05:00:00.000Z");
  });

  it("un mes puede ocupar cuatro o seis semanas", () => {
    expect(visibleDays("month", "2027-02-10")).toHaveLength(28);
    expect(visibleDays("month", "2026-08-10")).toHaveLength(42);
  });

  it("la semana empieza el lunes y el día es uno solo", () => {
    expect(visibleDays("week", "2026-11-29")[0]).toBe("2026-11-23");
    expect(visibleDays("day", "2026-11-29")).toEqual(["2026-11-29"]);
  });

  it("navegar por meses conserva el día o usa el último disponible", () => {
    expect(addMonths("2027-01-31", 1)).toBe("2027-02-28");
    expect(navigate("month", "2026-11-29", -1)).toBe("2026-10-29");
    expect(navigate("week", "2026-11-29", 1)).toBe("2026-12-06");
  });
});

describe("resumen del periodo", () => {
  const item = (key: string, kind: CalItem["kind"], from: string, to: string): CalItem => ({
    key,
    kind,
    fromMs: ms(from),
    toMs: ms(to),
    title: "",
  });
  const ahora = ms("2026-12-10T15:00:00Z");

  it("el periodo del mes deja fuera los días vecinos de la rejilla", () => {
    expect(periodRange("month", "2026-12-15", TZ)).toEqual({
      from: "2026-12-01T05:00:00.000Z",
      to: "2027-01-01T05:00:00.000Z",
    });
    expect(periodRange("week", "2026-12-15", TZ)).toEqual(visibleRange("week", "2026-12-15", TZ));
  });

  it("cuenta por tipo lo que toca el periodo y lista las reservas y cierres que aún no terminan", () => {
    const { counts, coming } = summarize(
      [
        item("noviembre", "reservation", "2026-11-30T15:00:00Z", "2026-11-30T16:00:00Z"),
        item("pasada", "mine", "2026-12-02T15:00:00Z", "2026-12-02T16:00:00Z"),
        item("evento", "event", "2026-12-12T15:00:00Z", "2026-12-12T17:00:00Z"),
        item("cierre", "closure", "2026-12-09T05:00:00Z", "2026-12-11T05:00:00Z"),
        item("futura", "reservation", "2026-12-20T15:00:00Z", "2026-12-20T16:00:00Z"),
      ],
      periodRange("month", "2026-12-10", TZ),
      ahora,
    );
    expect(counts).toEqual({ event: 1, mine: 1, reservation: 1, closure: 1 });
    expect(coming.map((i) => i.key)).toEqual(["cierre", "futura"]);
  });

  it("la fecha corta de cada evento nombra el mes en minúsculas", () => {
    expect(monthShort("2026-12-01")).toMatch(/^dic/);
    expect(monthShort("2026-03-31")).toMatch(/^mar/);
  });
});

describe("tramos y columnas", () => {
  const cruza = { fromMs: ms("2026-12-01T03:00:00Z"), toMs: ms("2026-12-01T07:00:00Z") };

  it("un intervalo que cruza la medianoche se parte por día", () => {
    expect(dayOffset(cruza.fromMs, cruza.toMs, TZ)).toBe(1);
    expect(segmentOnDay(cruza, "2026-11-30", TZ)).toMatchObject({ startMin: 1320, endMin: 1440 });
    expect(segmentOnDay(cruza, "2026-12-01", TZ)).toMatchObject({ startMin: 0, continuesBefore: true });
    expect(segmentOnDay(cruza, "2026-12-02", TZ)).toBeNull();
  });

  it("lo superpuesto comparte el ancho y lo separado lo ocupa entero", () => {
    const columnas = lanes([
      { startMin: 600, endMin: 720 },
      { startMin: 660, endMin: 780 },
      { startMin: 900, endMin: 960 },
    ]);
    expect(columnas).toEqual([
      { lane: 0, of: 2 },
      { lane: 1, of: 2 },
      { lane: 0, of: 1 },
    ]);
  });

  it("la rejilla muestra de 6 a 23 y se amplía si algo cae fuera", () => {
    expect(gridBounds([])).toEqual({ startMin: 360, endMin: 1380 });
    expect(gridBounds([{ startMin: 90, endMin: 1430, continuesBefore: false, continuesAfter: false }])).toEqual({
      startMin: 60,
      endMin: 1440,
    });
  });

  it("distingue la reserva propia de la ajena, que llega sin datos de nadie (INV-05)", () => {
    const items = toItems({
      from: "2026-12-01T05:00:00Z",
      to: "2026-12-02T05:00:00Z",
      items: [
        { kind: "reservation", starts_at: "2026-12-01T16:00:00Z", ends_at: "2026-12-01T17:00:00Z", mine: false },
        { kind: "reservation", starts_at: "2026-12-01T14:00:00Z", ends_at: "2026-12-01T15:00:00Z", mine: true },
      ],
    } as never);
    expect(items.map((i) => [i.kind, i.title])).toEqual([
      ["mine", null],
      ["reservation", null],
    ]);
  });
});

const evento = (e: Partial<SpaceEvent> = {}): SpaceEvent =>
  ({
    event_id: "e1",
    title: "Taller",
    starts_at: "2026-12-05T15:00:00Z",
    ends_at: "2026-12-05T17:00:00Z",
    is_public: true,
    capacity: 10,
    seats_left: 3,
    registration_open: true,
    ...e,
  }) as SpaceEvent;

describe("cupos e inscripción", () => {
  const antes = ms("2026-12-01T00:00:00Z");

  it("dice los cupos sin inventar un número cuando no hay límite", () => {
    expect(seatsLabel(evento({ capacity: null, seats_left: null })).key).toBe("events.seats.unlimited");
    expect(seatsLabel(evento({ seats_left: 1 })).key).toBe("events.seats.one");
    expect(seatsLabel(evento({ seats_left: 0 })).key).toBe("events.seats.full");
    expect(isFull(evento({ capacity: null, seats_left: null }))).toBe(false);
  });

  it("ordena la situación: inscrito, oferta, espera, cerrado, lleno y abierto", () => {
    const inscripcion = { event_id: "e1", status: "registered" } as EventRegistration;
    const espera = (status: string) => [{ event_id: "e1", status } as WaitlistEntry];
    expect(standing(evento(), [inscripcion], [], true, antes).kind).toBe("registered");
    expect(standing(evento(), [], espera("offered"), true, antes).kind).toBe("offered");
    expect(standing(evento(), [], espera("waiting"), true, antes).kind).toBe("waiting");
    expect(standing(evento({ registration_open: false }), [], [], true, antes).kind).toBe("closed");
    expect(standing(evento({ seats_left: 0 }), [], [], true, antes)).toEqual({ kind: "full", canWait: true });
    expect(standing(evento(), [], espera("expired"), true, antes).kind).toBe("open");
  });

  it("un evento empezado no admite cambios", () => {
    const despues = ms("2026-12-05T16:00:00Z");
    expect(standing(evento(), [], [], true, despues)).toEqual({ kind: "closed", reason: "events.state.started" });
    const mia = { event_id: "e1", status: "registered" } as EventRegistration;
    expect(standing(evento(), [mia], [], true, despues)).toMatchObject({ kind: "registered", canCancel: false });
  });

  it("valida título, horario y cupo", () => {
    const base: EventDraft = {
      title: " ",
      description: "",
      day: "2026-12-05",
      from: "12:00",
      to: "11:00",
      isPublic: true,
      capacity: "0",
      registrationOpen: true,
    };
    expect(Object.keys(validateEvent(base)).sort()).toEqual(["capacity", "title", "to"]);
    expect(validateEvent({ ...base, title: "Taller", to: "13:00", capacity: "" })).toEqual({});
  });
});
