import { describe, expect, it } from "vitest";
import { durationText, periodOf, periodRange, REFERENCE_PER_DAY } from "./model";

describe("desempeño de alarmas", () => {
  it("escribe las duraciones y no inventa un cero sin muestras", () => {
    expect(durationText(null)).toBeNull();
    expect(durationText(45)).toEqual({ key: "alarmPerf.duration.seconds", params: { s: 45 } });
    expect(durationText(5_400)).toEqual({ key: "alarmPerf.duration.hours", params: { h: 1, m: 30 } });
    expect(durationText(187_200)).toEqual({ key: "alarmPerf.duration.days", params: { d: 2, h: 4 } });
  });

  it("arma el periodo pedido y usa la referencia de EEMUA 191", () => {
    expect(periodOf("30")).toBe(30);
    expect(periodOf("12")).toBe(7);
    expect(periodRange(7, Date.parse("2026-11-30T00:00:00Z")).from).toBe("2026-11-23T00:00:00.000Z");
    expect(REFERENCE_PER_DAY).toBe(144);
  });
});
