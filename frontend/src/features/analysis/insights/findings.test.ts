// Hallazgos automáticos (CAMBIO-022): reglas fijas, ordenados por importancia, con cifra y bloque de destino; con pocos
// datos solo cuentan lo observado.
import { describe, expect, it } from "vitest";
import { registerMessages, t } from "../../../i18n";
import { analysisMessages } from "../../../i18n/es/analysis";
import { insightsMessages } from "../../../i18n/es/insights";
import { automaticFindings, fewData } from "./findings";
import { analysis } from "./fixture";
import { SECTIONS } from "./types";

registerMessages(analysisMessages);
registerMessages(insightsMessages);

describe("hallazgos automáticos", () => {
  it("van por importancia, apuntan a un bloque y no muestran códigos ni huecos", () => {
    const list = automaticFindings(analysis(7), analysis(7));
    expect(list[0]?.id).toBe("temperature-max");
    expect(list.map((i) => i.weight)).toEqual([...list.map((i) => i.weight)].sort((x, y) => y - x));
    expect(new Set(list.map((i) => i.id)).size).toBe(list.length);
    for (const item of list) {
      expect(SECTIONS).toContain(item.section);
      expect(item.text).toMatch(/\d/);
      expect(item.text).not.toMatch(/_|\{|\}|undefined|NaN|null|insights\./);
    }
  });

  it("solo habla de tendencia con siete días suficientes", () => {
    const rise = (days: number) => automaticFindings(analysis(days)).find((i) => i.id === "rise-temperature")!.text;
    expect(fewData(analysis(3))).toBe(true);
    expect(fewData(analysis(7))).toBe(false);
    // Texto fijo de cada plantilla, entre el nombre de la variable y la primera cifra.
    const wording = (key: "riseTrend" | "riseSeen") => t(`insights.finding.${key}`).split(":")[1]!.split("{")[0]!;
    expect(rise(3)).toContain(wording("riseSeen"));
    expect(rise(7)).toContain(wording("riseTrend"));
  });

  it("sin datos no afirma nada", () => {
    const empty = analysis(7, { series: [], days: [], episodes: [], occupancy_conditions: [] });
    expect(automaticFindings(empty)).toEqual([]);
    expect(fewData(empty)).toBe(true);
  });

  it("compara con el periodo anterior solo si hay diferencia", () => {
    const now = analysis(7);
    const before = analysis(7);
    expect(automaticFindings(now, before).some((i) => i.id.startsWith("compare-"))).toBe(false);
    before.days = before.days.map((d) => (d.variable === "temperature" ? { ...d, max: 29 } : d));
    expect(automaticFindings(now, before).some((i) => i.id === "compare-temperature")).toBe(true);
  });
});
