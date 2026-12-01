// Texto de cifras, horas y nombres del análisis, siempre en español y sin códigos internos (FE-96).
import { t, type Key } from "../../../i18n";
import { formatClock, formatDayMonth, formatHourOfDay } from "../../../lib/datetime";
import { formatNumber } from "../../../routes/panel/lib/format";
import { nameOf } from "../model";
import type { EpisodeKind, Threshold } from "./types";

/** Código del contrato escrito como parte de una clave del catálogo, que no admite guiones bajos. */
export const camel = (code: string) => code.replace(/_(\w)/g, (_, c: string) => c.toUpperCase());

export const variable = (code: string) => (code === "heat_index" ? t("insights.heatIndex") : nameOf(code));
export const kindName = (kind: EpisodeKind) => t(`insights.kind.${camel(kind)}` as Key);
export const levelName = (variableCode: string, level: string) => {
  const family = variableCode === "uv_index" ? "uv" : variableCode === "heat_index" ? "heat" : variableCode;
  const key = `insights.level.${camel(family)}.${camel(level)}` as Key;
  return t(key) ?? t("insights.level.other");
};
export const unitText = (code: string) =>
  code === "temperature" || code === "heat_index" ? "°C" : code === "relative_humidity" ? "%" : "";

export const amount = (v: number | null | undefined, code: string, digits = code === "occupancy" ? 0 : 1) => {
  if (v === null || v === undefined) return t("insights.noData");
  const unit = unitText(code);
  const text = formatNumber(v, digits);
  if (code === "occupancy") return text === "1" ? t("insights.person") : t("insights.people", { n: text });
  return unit ? `${text} ${unit}` : text;
};

export function duration(minutes: number): string {
  const total = Math.round(minutes);
  const h = Math.floor(total / 60);
  const m = total % 60;
  if (!h) return `${m} min`;
  return m ? `${h} h ${m} min` : `${h} h`;
}

export const day = (date: string) => formatDayMonth(date, { weekday: "short" });
export const clock = (ts: string, tz: string) => formatClock(ts, { tz });
export const hour = (h: number) => formatHourOfDay(h % 24);
export const hourSpan = (from: number, to = from + 1) => t("insights.span", { from: hour(from), to: hour(to) });
export const weekday = (dow: number) => t(`insights.dow.${dow}` as Key);
export const percent = (share: number) => `${formatNumber(share * 100, 0)} %`;

/** Umbral usado y su origen, tal como se muestra en cada bloque. */
export const thresholdText = (th: Threshold) => {
  const code =
    th.key === "uv" || th.key === "jump_uv"
      ? "uv_index"
      : th.key.includes("humidity")
        ? "relative_humidity"
        : "temperature";
  return t("insights.threshold.used", {
    name: t(`insights.criterion.${camel(th.key)}` as Key),
    value: amount(th.value, code),
    source: t(`insights.source.${camel(th.source)}` as Key),
  });
};
