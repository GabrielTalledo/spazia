// Pronóstico por espacio y consejo de visita (CAMBIO-019) con los tipos generados de contracts/openapi.
import type { components } from "../../api/schema";
import { getJson, type GetOptions } from "../../api/http";
import { send, spaceUrl } from "./api";

type Schemas = components["schemas"];
export type WeatherSettings = Schemas["WeatherSettings"];
export type SpaceWeather = Schemas["SpaceWeather"];
export type VisitAdvice = Schemas["VisitAdvice"];

export const weatherKey = (id: string) => ["weather", id] as const;
export const weatherSettingsKey = (id: string) => ["weather-settings", id] as const;

export const getWeather = (id: string, o?: GetOptions) => getJson<SpaceWeather>(`${spaceUrl(id)}/weather`, o);
export const getWeatherSettings = (id: string, o?: GetOptions) =>
  getJson<WeatherSettings>(`${spaceUrl(id)}/weather-settings`, o);
export const putWeatherSettings = (id: string, body: WeatherSettings) =>
  send<WeatherSettings>("PUT", `${spaceUrl(id)}/weather-settings`, body);
export const askVisitAdvice = (id: string) => send<VisitAdvice>("POST", `${spaceUrl(id)}/visit-advice`);
