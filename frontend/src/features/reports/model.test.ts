// Pruebas del modelo de reportes: periodos cerrados por tipo, validación y cuerpo de la solicitud.
import { describe, expect, it } from "vitest";
import { SECTIONS, limaToday, newForm, presetPeriod, toRequest, validateReport } from "./model";

describe("periodos", () => {
  it("ayer, los 7 días cerrados y el mes anterior completo", () => {
    expect(presetPeriod("daily", "2026-11-27")).toEqual({ start: "2026-11-26", end: "2026-11-26" });
    expect(presetPeriod("weekly", "2026-11-27")).toEqual({ start: "2026-11-20", end: "2026-11-26" });
    expect(presetPeriod("monthly", "2026-11-27")).toEqual({ start: "2026-10-01", end: "2026-10-31" });
    expect(presetPeriod("monthly", "2027-01-05")).toEqual({ start: "2026-12-01", end: "2026-12-31" });
    expect(presetPeriod("custom", "2026-11-27")).toBeNull();
  });
  it("hoy se cuenta en Lima, no en UTC", () => {
    expect(limaToday(new Date("2026-11-28T03:00:00Z"))).toBe("2026-11-27");
  });
});

describe("validación y solicitud", () => {
  const hoy = "2026-11-27";
  it("el formulario inicial es válido", () => {
    expect(validateReport(newForm(hoy), hoy)).toEqual({});
  });
  it("rechaza fechas desordenadas, futuras o de más de un año", () => {
    const f = { ...newForm(hoy), kind: "custom" as const };
    expect(validateReport({ ...f, start: "2026-11-10", end: "2026-11-01" }, hoy).end).toBe("reports.err.order");
    expect(validateReport({ ...f, start: "2026-11-10", end: "2026-12-01" }, hoy).end).toBe("reports.err.future");
    expect(validateReport({ ...f, start: "2025-01-01", end: "2026-11-01" }, hoy).end).toBe("reports.err.long");
    expect(validateReport({ ...f, start: "" }, hoy).start).toBe("reports.err.start");
  });
  it("exige al menos una sección", () => {
    expect(validateReport({ ...newForm(hoy), sections: [] }, hoy).sections).toBe("reports.err.sections");
  });
  it("con todas las secciones omite el campo; con algunas, las envía", () => {
    expect(toRequest(newForm(hoy))).not.toHaveProperty("sections");
    expect(toRequest({ ...newForm(hoy), sections: ["summary", "alerts"], format: "xlsx" })).toMatchObject({
      kind: "weekly",
      format: "xlsx",
      sections: ["summary", "alerts"],
    });
    expect(SECTIONS).toHaveLength(6);
  });
});
