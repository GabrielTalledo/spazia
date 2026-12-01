// Reglas de presentación del pronóstico (CAMBIO-019): estado del cielo por código de la OMM y horas por mostrar.
import type { Key } from "../../i18n";
import type { SpaceWeather } from "./weatherApi";

const SKY: readonly (readonly [number, Key])[] = [
  [0, "weather.sky.clear"],
  [2, "weather.sky.partly"],
  [3, "weather.sky.cloudy"],
  [48, "weather.sky.fog"],
  [57, "weather.sky.drizzle"],
  [67, "weather.sky.rain"],
  [77, "weather.sky.snow"],
  [82, "weather.sky.showers"],
  [86, "weather.sky.snow"],
  [99, "weather.sky.storm"],
];

/** Texto del estado del cielo; un código ausente o fuera de la tabla no muestra nada. */
export function skyOf(code: number | null | undefined): Key | null {
  if (code === null || code === undefined || code < 0) return null;
  return SKY.find(([max]) => code <= max)?.[1] ?? null;
}

const HOUR = 3_600_000;

/** Las próximas horas, incluida la que está en curso. */
export function nextHours(hours: SpaceWeather["hours"], now: number, count = 6): SpaceWeather["hours"] {
  return hours.filter((h) => Date.parse(h.at) > now - HOUR).slice(0, count);
}
