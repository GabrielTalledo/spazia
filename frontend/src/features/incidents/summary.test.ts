import { describe, expect, it } from "vitest";
import type { Incident } from "./api";
import {
  ageInDays,
  countBy,
  dailyCounts,
  pendingOldestFirst,
  recentlyClosed,
  byDayPart,
  byWeekday,
  scaleMax,
} from "./summary";

const incident = (id: string, status: Incident["status"], created_at: string): Incident => ({
  incident_id: id,
  space_id: "s",
  category: "other",
  description: "Descripción de prueba",
  status,
  created_at,
  updated_at: created_at,
  resolution_note: null,
  work_item: null,
});

// 2026-11-30 12:00 en Lima.
const NOW = Date.parse("2026-11-30T17:00:00Z");
const items = [
  incident("a", "open", "2026-11-30T06:57:00Z"),
  incident("b", "in_progress", "2026-11-28T15:00:00Z"),
  // 04:00 UTC del 29 es todavía el 28 en Lima.
  incident("c", "resolved", "2026-11-29T04:00:00Z"),
];

describe("resumen de la bandeja", () => {
  it("cuenta cada valor, también los que están en cero", () => {
    expect(countBy(items, ["open", "dismissed"] as const, (i) => i.status as "open" | "dismissed")).toEqual([
      { key: "open", count: 1 },
      { key: "dismissed", count: 0 },
    ]);
  });

  it("agrupa las llegadas por día de Lima", () => {
    expect(dailyCounts(items, NOW, 3)).toEqual([
      { day: "2026-11-28", count: 2 },
      { day: "2026-11-29", count: 0 },
      { day: "2026-11-30", count: 1 },
    ]);
  });

  it("mide la antigüedad en días de calendario", () => {
    expect(ageInDays(items[0]!.created_at, NOW)).toBe(0);
    expect(ageInDays(items[2]!.created_at, NOW)).toBe(2);
  });

  it("deja solo lo pendiente, con lo más antiguo primero", () => {
    expect(pendingOldestFirst(items).map((i) => i.incident_id)).toEqual(["b", "a"]);
  });
});

describe("cerradas hace poco", () => {
  it("deja lo resuelto o descartado, con el último cambio primero", () => {
    const row = (status: string, updated_at: string) =>
      ({ status, updated_at, created_at: "2026-03-01T00:00:00Z" }) as Incident;
    const list = [
      row("open", "2026-03-09T00:00:00Z"),
      row("resolved", "2026-03-02T00:00:00Z"),
      row("dismissed", "2026-03-03T00:00:00Z"),
    ];
    expect(recentlyClosed(list, 5).map((i) => i.status)).toEqual(["dismissed", "resolved"]);
  });
});

describe("eje y momento de los reportes", () => {
  const at = (created_at: string) => ({ created_at }) as Parameters<typeof byWeekday>[0][number];

  it("el eje llega al menos a 4 y sube de cuatro en cuatro", () => {
    expect([scaleMax([]), scaleMax([0, 1]), scaleMax([4]), scaleMax([5, 2]), scaleMax([9])]).toEqual([4, 4, 4, 8, 12]);
  });

  it("agrupa por día de la semana y tramo en hora de Lima", () => {
    // Lunes 30 de noviembre de 2026 a las 23:30 en Lima es ya martes en UTC.
    const items = [at("2026-12-01T04:30:00Z"), at("2026-11-30T15:00:00Z")];
    expect(byWeekday(items).filter((r) => r.count)).toEqual([{ key: "mon", count: 2 }]);
    expect(byDayPart(items).map((r) => r.count)).toEqual([0, 1, 0, 1]);
  });
});
