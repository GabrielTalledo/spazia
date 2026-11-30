// Horario del espacio (FE-80): lectura del contrato, edición en texto y día en la zona del espacio.
import { describe, expect, it } from "vitest";
import { formatIntervals, hasNoHours, isAllDay, parseIntervals, readHours, todayIn } from "./hours";

describe("hours", () => {
  it("lee el horario del contrato y lo muestra", () => {
    const h = readHours({
      mon: [
        ["06:00", "12:00"],
        ["14:00", "22:00"],
      ],
      tue: "x",
    });
    expect(formatIntervals(h.mon)).toBe("06:00–12:00, 14:00–22:00");
    expect(h.tue).toBeUndefined();
  });

  it("valida formato, orden y solapes", () => {
    expect(parseIntervals("14:00-22:00, 06:00 – 12:00")).toEqual({
      tramos: [
        ["06:00", "12:00"],
        ["14:00", "22:00"],
      ],
      problem: null,
    });
    expect(parseIntervals("").tramos).toEqual([]);
    expect(parseIntervals("6-12").problem).toBe("format");
    expect(parseIntervals("12:00-06:00").problem).toBe("order");
    expect(parseIntervals("06:00-12:00, 11:00-13:00").problem).toBe("overlap");
  });

  it("calcula el día en la zona del espacio", () => {
    const lunesLima = Date.parse("2026-11-30T15:00:00Z");
    expect(todayIn("America/Lima", lunesLima)).toBe("mon");
    expect(todayIn("Asia/Tokyo", Date.parse("2026-11-29T20:00:00Z"))).toBe("mon");
  });

  it("reconoce el día completo y la falta de horario", () => {
    expect(isAllDay([["00:00", "00:00"]])).toBe(true);
    expect(isAllDay([["00:00:00", "23:59:00"]])).toBe(true);
    expect(isAllDay([["06:00", "22:00"]])).toBe(false);
    expect(hasNoHours(readHours(undefined))).toBe(true);
    expect(hasNoHours(readHours({ mon: [["06:00", "22:00"]] }))).toBe(false);
  });
});
