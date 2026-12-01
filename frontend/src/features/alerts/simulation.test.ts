// Pruebas de la presentación de la prueba de reglas (CAMBIO-019): franja del periodo, duraciones y episodios recientes.
import { describe, expect, it } from "vitest";
import type { AlertRuleSimulation } from "./api";
import { recentEpisodes, segments, spanMessage } from "./simulation";

const SIM: AlertRuleSimulation = {
  from: "2026-11-23T00:00:00Z",
  to: "2026-11-30T00:00:00Z",
  sample_count: 100,
  fired_count: 2,
  total_seconds: 90_000,
  episodes: [
    { opened_at: "2026-11-24T00:00:00Z", closed_at: "2026-11-25T00:00:00Z", duration_seconds: 86_400, peak_value: 33 },
    { opened_at: "2026-11-29T23:00:00Z", closed_at: null, duration_seconds: 3600, peak_value: null },
  ],
  unavailable_reason: null,
};

describe("prueba de una regla", () => {
  it("ubica cada alarma en la franja, la abierta hasta el final, y lista la más reciente primero", () => {
    const [primera, abierta] = segments(SIM);
    expect(primera.left).toBeCloseTo(100 / 7);
    expect(primera.width).toBeCloseTo(100 / 7);
    expect(abierta.left + abierta.width).toBeCloseTo(100);
    expect(recentEpisodes(SIM)[0].closed_at).toBeNull();
    expect(spanMessage(90_000)).toEqual({ key: "alerts.rules.sim.span.days", params: { d: 1, h: 1 } });
    expect(spanMessage(3900)).toEqual({ key: "alerts.rules.sim.span.hours", params: { h: 1, m: 5 } });
  });
});
