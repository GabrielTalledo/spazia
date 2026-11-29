// Series semanales (FE-07, RF-10), lista de espera (FE-05) y sugerencias (FE-13): reglas puras de la interfaz.
import { describe, expect, it } from "vitest";
import { conflictKey, isoWeekday, nextOccurrence, occurrenceDates, validateSeries, type Series } from "./series";
import { severityLevel } from "./suggestions";
import { activeEntries, isLiveOffer, minutesLeft, type WaitlistEntry } from "./waitlist";

describe("series semanales", () => {
  it("cuenta semanas desde la primera fecha y respeta la frecuencia", () => {
    expect(isoWeekday("2026-11-30")).toBe(1);
    expect(occurrenceDates([3, 1], 1, "2026-12-01", "2026-12-14")).toEqual([
      "2026-12-02",
      "2026-12-07",
      "2026-12-09",
      "2026-12-14",
    ]);
    expect(occurrenceDates([1], 2, "2026-11-30", "2026-12-28")).toEqual(["2026-11-30", "2026-12-14", "2026-12-28"]);
  });

  it("rechaza lo que el servidor rechazaría: sin días, fuera de plazo, sin fechas o demasiadas", () => {
    expect(validateSeries([], 1, "2026-12-01", "2026-12-31")?.key).toBe("bookings.series.noDays");
    expect(validateSeries([1], 1, "2026-12-01", "2027-07-01")?.key).toBe("bookings.series.untilRange");
    expect(validateSeries([1], 1, "2026-12-01", "2026-12-03")?.key).toBe("bookings.series.noDates");
    expect(validateSeries([1, 2], 1, "2026-12-01", "2027-03-31")?.key).toBe("bookings.series.tooMany");
    expect(validateSeries([2], 1, "2026-12-01", "2026-12-31")).toBeNull();
  });

  it("un motivo desconocido cae en un texto general", () => {
    expect(conflictKey("slot_taken")).toBe("bookings.series.reason.slotTaken");
    expect(conflictKey("otra_cosa")).toBe("bookings.series.reason.other");
    expect(conflictKey(null)).toBe("bookings.series.reason.other");
  });

  it("la próxima fecha es la primera vigente en pie", () => {
    const fecha = (starts_at: string, status: string) => ({ starts_at, ends_at: starts_at, status });
    const serie = {
      occurrences: [
        fecha("2026-12-15T15:00:00Z", "pending"),
        fecha("2026-12-08T15:00:00Z", "conflict"),
        fecha("2026-11-01T15:00:00Z", "created"),
      ],
    } as unknown as Series;
    expect(nextOccurrence(serie, Date.parse("2026-12-01T00:00:00Z"))?.starts_at).toBe("2026-12-15T15:00:00Z");
  });
});

describe("lista de espera y sugerencias", () => {
  const ahora = Date.parse("2026-12-01T12:00:00Z");
  const entrada = (waitlist_entry_id: string, status: string, offer_expires_at?: string) =>
    ({ waitlist_entry_id, status, offer_expires_at }) as WaitlistEntry;

  it("muestra primero las ofertas vigentes y oculta las vencidas", () => {
    const lista = [
      entrada("a", "waiting"),
      entrada("b", "offered", "2026-12-01T11:59:00Z"),
      entrada("c", "offered", "2026-12-01T12:20:00Z"),
      entrada("d", "left"),
    ];
    expect(activeEntries(lista, ahora).map((e) => e.waitlist_entry_id)).toEqual(["c", "a"]);
    expect(isLiveOffer(lista[1], ahora)).toBe(false);
    expect(minutesLeft("2026-12-01T12:20:30Z", ahora)).toBe(20);
    expect(minutesLeft("2026-12-01T11:00:00Z", ahora)).toBe(0);
  });

  it("traduce la severidad de 0 a 4 sin salirse de la escala", () => {
    expect([0, 2, 4, 9].map(severityLevel)).toEqual(["low", "high", "extreme", "extreme"]);
  });
});
