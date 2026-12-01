import { describe, expect, it } from "vitest";
import type { BookingPolicy, ConditionCode, SeverityLevel, Slot } from "./api";
import { conditionCodes, suggestSlots } from "./model";
import { viewOf } from "./SlotGrid";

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

const hora = (h: number) => `2026-12-01T${String(h).padStart(2, "0")}:00:00Z`;
const variable = (code: ConditionCode, value: number | null, level: SeverityLevel | null) => ({
  variable: code,
  value,
  level,
  category: null,
  basis: value === null ? ("insufficient_data" as const) : ("hourly_profile" as const),
});
const franja = (h: number, uv: number | null, temp: number | null, status: Slot["status"] = "free"): Slot => {
  const nivelUv: SeverityLevel | null = uv === null ? null : uv >= 6 ? "high" : "low";
  const nivelTemp: SeverityLevel | null = temp === null ? null : temp >= 32 ? "moderate" : "low";
  return {
    starts_at: hora(h),
    ends_at: hora(h + 1),
    status,
    expected_condition: {
      level: nivelUv,
      basis: uv === null ? "insufficient_data" : "hourly_profile",
      variables: [variable("uv_index", uv, nivelUv), variable("temperature", temp, nivelTemp)],
    },
  };
};

describe("horarios sugeridos", () => {
  const franjas = [franja(8, 1, 18), franja(9, 2, 17), franja(10, 8, 15), franja(11, 3, 25)];

  it("elige entre las libres y futuras la de menor UV, menor temperatura y mejor combinado", () => {
    const r = suggestSlots(franjas, Date.parse("2026-12-01T08:30:00Z"), policy);
    expect(r.map((s) => [s.kind, s.index, s.value])).toEqual([
      ["uv", 1, 2],
      ["temperature", 2, 15],
      ["combined", 1, null],
    ]);
    expect(r[0].level).toBe("low");
  });

  it("evalúa toda la duración mínima y descarta las ocupadas", () => {
    const r = suggestSlots(
      [franja(8, 1, 18, "reserved"), franja(9, 2, 17), franja(10, 8, 15), franja(11, 3, 25)],
      Date.parse("2026-12-01T07:00:00Z"),
      { ...policy, min_minutes: 120 },
    );
    expect(r[0]).toMatchObject({ index: 1, count: 2, value: 8, level: "high" });
  });

  it("sin historial no sugiere y sin franjas por delante devuelve vacío", () => {
    const sin = [franja(8, null, null), franja(9, null, null)];
    expect(suggestSlots(sin, Date.parse(hora(7)), policy).map((s) => s.index)).toEqual([null, null, null]);
    expect(suggestSlots(franjas, Date.parse(hora(20)), policy)).toEqual([]);
  });

  it("solo ofrece las variables que el espacio informa", () => {
    expect(conditionCodes(franjas)).toEqual(["uv_index", "temperature"]);
  });
});

describe("franja en curso", () => {
  it("se muestra en curso hasta que termina", () => {
    const s = franja(8, 1, 18);
    expect(viewOf(s, Date.parse("2026-12-01T08:30:00Z"), [], [])).toBe("ongoing");
    expect(viewOf(s, Date.parse(hora(9)), [], [])).toBe("past");
    expect(viewOf(s, Date.parse(hora(7)), [], [])).toBe("free");
  });
});
