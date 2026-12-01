// Lógica pura de la prueba de una regla con los últimos 7 días (CAMBIO-019): duración en palabras, posición de cada alarma
// en la franja del periodo y episodios recientes. Sin React para probarla aislada.
import type { AlertRuleSimulation } from "./api";
import type { Message } from "./model";

export type Episode = AlertRuleSimulation["episodes"][number];

/** Episodios que se listan; la franja muestra todos los recibidos. */
export const LISTED_EPISODES = 5;

/** Duración en minutos, horas o días; lo que dura menos de un minuto se dice como tal. */
export function spanMessage(segundos: number): Message {
  const min = Math.round(segundos / 60);
  if (min < 1) return { key: "alerts.rules.sim.span.short" };
  if (min < 60) return { key: "alerts.rules.sim.span.minutes", params: { n: min } };
  const h = Math.floor(min / 60);
  if (h < 24) return { key: "alerts.rules.sim.span.hours", params: { h, m: min % 60 } };
  return { key: "alerts.rules.sim.span.days", params: { d: Math.floor(h / 24), h: h % 24 } };
}

/** Tramo de cada alarma en la franja, en porcentaje del periodo y recortado a sus extremos. */
export function segments(s: AlertRuleSimulation): { id: string; left: number; width: number }[] {
  const desde = Date.parse(s.from);
  const total = Date.parse(s.to) - desde;
  if (!(total > 0)) return [];
  const pct = (t: number) => Math.min(100, Math.max(0, ((t - desde) / total) * 100));
  return s.episodes.map((e) => {
    const left = pct(Date.parse(e.opened_at));
    const right = pct(e.closed_at ? Date.parse(e.closed_at) : Date.parse(s.to));
    return { id: e.opened_at, left, width: right - left };
  });
}

/** Los más recientes primero. */
export const recentEpisodes = (s: AlertRuleSimulation): Episode[] =>
  [...s.episodes].reverse().slice(0, LISTED_EPISODES);

export const firedMessage = (n: number): Message =>
  n === 1 ? { key: "alerts.rules.sim.fired.one" } : { key: "alerts.rules.sim.fired.other", params: { n } };
