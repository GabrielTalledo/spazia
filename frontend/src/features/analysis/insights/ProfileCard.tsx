// Gráfico del perfil de 24 horas de una variable: mediana, banda P10–P90, categorías, umbral, mayor subida, datos
// destacados, definición y tabla. Las horas sin datos quedan en blanco.
import { Info } from "lucide-react";
import { BandChart } from "../../../charts/BandChart";
import { ChartDataTable } from "../../../charts/ChartDataTable";
import { t } from "../../../i18n";
import { profile, profileFacts, thresholdOf, unitOf, type HourStat, type LocalParts } from "./data";
import * as f from "./format";
import { levelColors } from "./scales";
import type { SpaceAnalysis } from "./types";

export type Split = "all" | "week" | "previous";

/** Límites oficiales de cada categoría (OMS para el UV, NWS para el índice de calor). */
const ZONES: Record<string, { level: string; from: number; to?: number }[]> = {
  uv_index: [
    { level: "low", from: 0, to: 3 },
    { level: "moderate", from: 3, to: 6 },
    { level: "high", from: 6, to: 8 },
    { level: "very_high", from: 8, to: 11 },
    { level: "extreme", from: 11 },
  ],
  heat_index: [
    { level: "caution", from: 26.7, to: 32.2 },
    { level: "extreme_caution", from: 32.2, to: 39.4 },
    { level: "danger", from: 39.4, to: 51.7 },
    { level: "extreme_danger", from: 51.7 },
  ],
};

export interface ProfileProps {
  a: SpaceAnalysis;
  previous?: SpaceAnalysis;
  code: string;
  split: Split;
  /** Otra variable superpuesta, solo en la vista de todo el periodo. */
  overlay?: string;
  active: number | null;
  onActive: (hour: number | null) => void;
  height?: number;
}

const statsOf = (a: SpaceAnalysis, code: string, keep?: (p: LocalParts) => boolean): HourStat[] =>
  profile(a.series.find((s) => s.variable === code)?.points ?? [], a.timezone, keep);

export function ProfileCard({ a, previous, code, split, overlay, active, onActive, height = 200 }: ProfileProps) {
  const weekdays = split === "week";
  const stats = statsOf(a, code, weekdays ? (p) => p.dow < 5 : undefined);
  const other =
    split === "week"
      ? statsOf(a, code, (p) => p.dow >= 5)
      : split === "previous" && previous
        ? statsOf(previous, code)
        : overlay && overlay !== code
          ? statsOf(a, overlay)
          : null;
  const otherCode = split === "all" ? overlay : code;
  const otherName =
    split === "week"
      ? t("insights.profile.weekend")
      : split === "previous"
        ? t("insights.profile.before")
        : otherCode
          ? f.variable(otherCode)
          : "";
  const name = f.variable(code);
  const facts = profileFacts(stats, code);
  const n = stats.reduce((s, x) => s + x.n, 0);
  const limit = thresholdOf(a, code === "uv_index" ? "uv" : code === "relative_humidity" ? "humidity" : code)?.value;
  const subtitle = facts.rise
    ? t("insights.profile.subtitle.rise", {
        span: f.hourSpan(facts.rise.from, facts.rise.to),
        value: f.amount(facts.rise.delta, code),
      })
    : facts.peak
      ? t("insights.profile.subtitle.peak", { time: f.hour(facts.peak.hour) })
      : null;

  const second = (hour: number) => (other ? ` · ${otherName}: ${f.amount(other[hour]!.p50, otherCode!)}` : "");
  const mark = active === null ? undefined : stats[active];
  const detail = !mark
    ? t("insights.profile.hoverHint")
    : mark.p50 === null
      ? t("insights.profile.detailNone", { span: f.hourSpan(mark.hour) }) + second(mark.hour)
      : t("insights.profile.detail", {
          span: f.hourSpan(mark.hour),
          value: f.amount(mark.p50, code),
          low: f.amount(mark.p10, code),
          high: f.amount(mark.p90, code),
        }) + second(mark.hour);

  return (
    <figure className="flex min-w-0 flex-col gap-1">
      <figcaption>
        <p className="text-sm font-semibold text-fg">
          {name} {unitOf(a, code) ? `(${unitOf(a, code)})` : ""}
        </p>
        {subtitle ? <p className="num text-xs text-fg-2">{subtitle}</p> : null}
      </figcaption>
      {n === 0 ? (
        <p className="rounded-control border border-dashed border-border-strong bg-sunken p-3 text-sm text-fg-2">
          {t("insights.profile.none")}
        </p>
      ) : (
        <>
          <BandChart
            width={420}
            height={height}
            ariaLabel={`${t("insights.profile.title")}: ${name}`}
            points={stats.map((s) => ({ label: String(s.hour), p10: s.p10, p50: s.p50, p90: s.p90 }))}
            formatValue={(v) => String(Math.round(v * 10) / 10)}
            threshold={limit}
            zones={ZONES[code]?.map((z) => ({ from: z.from, to: z.to, color: levelColors(code, z.level).bg }))}
            highlight={facts.rise ?? undefined}
            overlay={other?.map((s) => s.p50)}
            overlayShared={split !== "all"}
            corner={facts.peak ? t("insights.profile.max", { value: f.amount(facts.peak.p50, code) }) : undefined}
            active={active}
            onActive={onActive}
            detail={detail}
          />
          {other ? (
            <p className="text-xs text-fg-2">
              {split === "week" ? `${t("insights.profile.weekdays")} · ` : ""}
              {t("insights.profile.overlayNote", {
                name: otherName,
                unit: unitOf(a, otherCode!) || f.variable(otherCode!),
              })}
            </p>
          ) : null}
          <p className="num text-xs text-fg-2">
            {t("insights.profile.facts", {
              peak: facts.peak ? f.hour(facts.peak.hour) : t("insights.noData"),
              low: facts.low ? f.hour(facts.low.hour) : t("insights.noData"),
              fall: facts.fall
                ? `${f.hourSpan(facts.fall.from, facts.fall.to)} (${f.amount(facts.fall.delta, code)})`
                : t("insights.noData"),
            })}
          </p>
        </>
      )}
      <div className="flex flex-wrap items-center justify-between gap-x-2 text-xs text-fg-3">
        <span className="num">{t("insights.profile.n", { n })}</span>
        <details>
          <summary className="inline-flex min-h-6 cursor-pointer items-center gap-1 rounded-chip select-none">
            <Info size={14} aria-hidden="true" />
            {t("insights.info")}
          </summary>
          <p className="mt-1 max-w-prose text-fg-2">
            {t("insights.profile.definition")}
            {limit === undefined ? "" : ` ${t("insights.profile.threshold", { value: f.amount(limit, code) })}`}
          </p>
        </details>
      </div>
      {n ? (
        <ChartDataTable
          caption={`${t("insights.profile.title")}: ${name}`}
          columns={[
            { key: "hour", label: t("insights.profile.title"), format: (v) => f.hourSpan(Number(v)) },
            { key: "p10", label: "P10", format: (v) => f.amount(v, code) },
            { key: "p50", label: "P50", format: (v) => f.amount(v, code) },
            { key: "p90", label: "P90", format: (v) => f.amount(v, code) },
            { key: "n", label: "n" },
          ]}
          rows={stats}
          limit={24}
        />
      ) : null}
    </figure>
  );
}
