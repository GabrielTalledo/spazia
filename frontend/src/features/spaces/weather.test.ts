import { describe, expect, it } from "vitest";
import { nextHours, skyOf } from "./weather";

const hora = (h: number) => ({
  at: `2026-11-30T${h}:00:00Z`,
  temperature: null,
  rain_probability_percent: null,
  wind_speed: null,
  weather_code: null,
});

describe("pronóstico del espacio", () => {
  it("traduce el código del cielo y calla ante uno ausente", () => {
    expect(skyOf(0)).toBe("weather.sky.clear");
    expect(skyOf(61)).toBe("weather.sky.rain");
    expect(skyOf(95)).toBe("weather.sky.storm");
    expect(skyOf(null)).toBeNull();
  });

  it("muestra desde la hora en curso", () => {
    const horas = nextHours([hora(18), hora(20), hora(21), hora(22)], Date.parse("2026-11-30T20:30:00Z"), 2);
    expect(horas.map((h) => h.at)).toEqual(["2026-11-30T20:00:00Z", "2026-11-30T21:00:00Z"]);
  });
});
