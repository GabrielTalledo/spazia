import { describe, expect, it } from "vitest";
import { registerMessages, t } from "../../i18n";
import { analysisMessages } from "../../i18n/es/analysis";
import type { Anomaly } from "./api";
import { dayStart, findings, instants, nameOf, peak, today } from "./model";

registerMessages(analysisMessages);

const episode = (variable: string, minutes: number): Anomaly => ({
  anomaly_id: `a-${variable}-${minutes}`,
  space_id: "s",
  variable,
  unit: null,
  rule: "abrupt_jump",
  rule_label: "Salto brusco",
  started_at: "2026-11-28T17:00:00Z",
  ended_at: "2026-11-28T17:05:00Z",
  minutes,
  observed: 30,
  reference: 22,
  threshold: 5,
  explanation: "Subió de golpe.",
});

describe("hallazgos del análisis", () => {
  it("sin episodios lo dice, y sin datos cargados no afirma nada", () => {
    expect(findings({ days: 7 })).toEqual([]);
    expect(findings({ days: 7, anomalies: { items: [], total: 0 } })[0]?.text).toBe(
      t("analysis.finding.quiet", { days: 7 }),
    );
  });

  it("resume el total, la variable más frecuente y el episodio más largo sin códigos", () => {
    const items = [episode("temp_c", 3), episode("temp_c", 12), episode("uv_index", 1)];
    const out = findings({ days: 30, anomalies: { items, total: 3 } });
    expect(out.map((f) => f.id)).toEqual(["total", "frequent", "longest"]);
    expect(out.map((f) => f.text).join(" ")).not.toMatch(/temp_c|uv_index/);
  });

  it("no usa el pronóstico oculto ni la serie oficial ausente", () => {
    const forecast = {
      space_id: "s",
      date: "2026-11-30",
      available: false,
      label: "Referencial, no confiable" as const,
      days_with_data: 10,
      weekday_samples: 1,
      reason: "insufficient_history" as const,
      points: [],
    };
    const uvi = { space_id: "s", date: "2026-11-29", official_available: false, source: null, hours: [] };
    expect(findings({ days: 7, forecast, uvi })).toEqual([]);
  });

  it("el máximo ignora los huecos y la fecha sale en hora del espacio", () => {
    expect(peak([null, 4, 2], (v) => v)?.value).toBe(4);
    expect(peak([null], (v) => v)).toBeNull();
    expect(today(Date.parse("2026-11-29T03:00:00Z"))).toBe("2026-11-28");
    expect(nameOf("campo_raro")).not.toContain("_");
  });
});

describe("inicio del día en la zona del espacio", () => {
  it("usa la zona indicada y no un desfase fijo", () => {
    expect(dayStart("2026-11-29")).toBe(Date.parse("2026-11-29T05:00:00Z") / 1000);
    expect(dayStart("2026-07-01", "Europe/Madrid")).toBe(Date.parse("2026-06-30T22:00:00Z") / 1000);
  });
});

describe("rango de los patrones", () => {
  it("convierte fechas civiles en instantes del espacio, con el último día completo", () => {
    expect(instants({ from: "2026-10-30", to: "2026-11-29" }, "America/Lima")).toEqual({
      from: "2026-10-30T05:00:00Z",
      to: "2026-11-30T05:00:00Z",
    });
  });
});
