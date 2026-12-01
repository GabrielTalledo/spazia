// Cálculos de presentación del desempeño de alarmas: periodos, referencia de EEMUA 191 y duraciones legibles.

export const PERIODS = [7, 30, 90] as const;
export type Period = (typeof PERIODS)[number];

/** EEMUA 191: cerca de 1 alarma cada 10 minutos por operador en régimen estable. */
export const REFERENCE_PER_HOUR = 6;
export const REFERENCE_PER_DAY = REFERENCE_PER_HOUR * 24;

export const periodOf = (text: string | null): Period => PERIODS.find((p) => String(p) === text) ?? PERIODS[0];

export const periodRange = (period: Period, now: number) => ({
  from: new Date(now - period * 86_400_000).toISOString(),
  to: new Date(now).toISOString(),
});

export type DurationText =
  | { key: "alarmPerf.duration.seconds"; params: { s: number } }
  | { key: "alarmPerf.duration.minutes"; params: { m: number } }
  | { key: "alarmPerf.duration.hours"; params: { h: number; m: number } }
  | { key: "alarmPerf.duration.days"; params: { d: number; h: number } };

/** Duración en las dos unidades que importan; `null` sin muestras para mostrar «Sin dato». */
export function durationText(seconds: number | null): DurationText | null {
  if (seconds === null) return null;
  const s = Math.round(seconds);
  if (s < 60) return { key: "alarmPerf.duration.seconds", params: { s } };
  const minutes = Math.round(s / 60);
  if (minutes < 60) return { key: "alarmPerf.duration.minutes", params: { m: minutes } };
  if (minutes < 48 * 60)
    return { key: "alarmPerf.duration.hours", params: { h: Math.floor(minutes / 60), m: minutes % 60 } };
  const hours = Math.round(minutes / 60);
  return { key: "alarmPerf.duration.days", params: { d: Math.floor(hours / 24), h: hours % 24 } };
}
