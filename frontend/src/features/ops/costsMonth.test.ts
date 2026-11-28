// Mes en español y metas en palabras (FE-93): no dependen del idioma del navegador ni muestran siglas de medición.
import { describe, expect, it } from "vitest";
import { registerMessages } from "../../i18n";
import { monthLabel, monthsBack, parseMonth, shiftMonth } from "./costsModel";
import { opsMessages } from "./messages";
import { sloTarget } from "./model";

registerMessages(opsMessages);

const slo = (target: string) => ({ code: "RNF-01", name: "", target, value: 3, unit: "s", window: "1 h", met: true });

describe("selector de mes", () => {
  it("nombra el mes en español y cruza el año", () => {
    expect(monthLabel("2026-09")).toBe("Setiembre de 2026");
    expect(shiftMonth("2026-01", -1)).toBe("2025-12");
    expect(shiftMonth("2025-12", 1)).toBe("2026-01");
    expect(monthsBack("2026-02", 3)).toEqual(["2026-02", "2026-01", "2025-12"]);
  });
  it("acepta el formato del calendario o el nombre del mes", () => {
    const meses = monthsBack("2026-11", 24);
    expect(parseMonth("2026-09", meses)).toBe("2026-09");
    expect(parseMonth(" setiembre de 2026 ", meses)).toBe("2026-09");
    expect(parseMonth("Septiembre de 2026", meses)).toBe("2026-09");
    expect(parseMonth("sept", meses)).toBeNull();
  });
});

describe("metas de servicio", () => {
  it("las dice en palabras", () => {
    expect(sloTarget(slo("p95 <= 5 s"))).toBe("Meta: 95 de cada 100 por debajo de 5 s");
    expect(sloTarget(slo("sonda >= 99.5 %"))).toBe("Meta: la comprobación externa responde ≥ 99.5 % de las veces");
    expect(sloTarget(slo("errores <= 1 %"))).toBe("Meta: ≤ 1 %");
    for (const s of ["p95 <= 5 s", "sonda >= 99.5 %"]) expect(sloTarget(slo(s))).not.toMatch(/p95|sonda|<=|>=/);
  });
});
