// Exposición diaria: tiempo en cada categoría de UV y de calor y dosis UV en SED (calculada). Los gráficos comparten
// el cursor: el mismo día se marca en todos.
import { SunMedium } from "lucide-react";
import { useState } from "react";
import { ChartDataTable } from "../../../charts/ChartDataTable";
import { StackedBars } from "../../../charts/StackedBars";
import { t } from "../../../i18n";
import { formatNumber } from "../../../routes/panel/lib/format";
import { Block, Note } from "./Block";
import { daysOf, has } from "./data";
import * as f from "./format";
import { LEVELS, levelColors } from "./scales";
import type { SpaceAnalysis } from "./types";

interface Group {
  active: number | null;
  onActive: (i: number | null) => void;
}

function Categories({ a, variable, active, onActive }: { a: SpaceAnalysis; variable: string } & Group) {
  const byDate = new Map(daysOf(a, variable).map((d) => [d.date, d]));
  const rows = a.calendar.map(({ date }) => {
    const d = byDate.get(date);
    const minutes = d?.minutes ? Object.fromEntries((d.categories ?? []).map((c) => [c.level, c.minutes])) : null;
    return { date, minutes };
  });
  const levels = (LEVELS[variable] ?? []).filter((l) => rows.some((r) => r.minutes?.[l]));
  const row = active === null ? undefined : rows[active];
  const detail = row
    ? `${f.day(row.date)}: ${
        row.minutes
          ? levels
              .filter((l) => row.minutes![l])
              .map((l) => `${f.levelName(variable, l)} ${f.duration(row.minutes![l]!)}`)
              .join(" · ")
          : t("insights.noData")
      }`
    : t("insights.profile.hoverHint");
  const label = t("insights.exposure.label", { variable: f.variable(variable) });
  return (
    <figure className="flex min-w-0 flex-col gap-1">
      <figcaption className="text-sm font-semibold text-fg">{label}</figcaption>
      <ul className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-fg-2">
        {levels.map((l) => (
          <li key={l} className="flex items-center gap-1">
            <span
              aria-hidden="true"
              className="size-2.5 rounded-[2px]"
              style={{ background: levelColors(variable, l).bg }}
            />
            {f.levelName(variable, l)}
          </li>
        ))}
      </ul>
      <StackedBars
        ariaLabel={label}
        items={rows.map((r) => ({
          label: r.date.slice(8),
          segments: r.minutes && levels.map((l) => ({ value: r.minutes![l] ?? 0, color: levelColors(variable, l).bg })),
        }))}
        formatValue={(v) => f.duration(v)}
        active={active}
        onActive={onActive}
        detail={detail}
      />
      <ChartDataTable
        caption={label}
        columns={[
          { key: "date", label: t("insights.variability.date"), format: (v) => f.day(String(v)) },
          ...levels.map((l) => ({
            key: l,
            label: f.levelName(variable, l),
            format: (v: unknown) => (typeof v === "number" ? f.duration(v) : t("insights.noData")),
          })),
        ]}
        rows={rows.map((r): Record<string, string | number | null> => ({
          date: r.date,
          ...Object.fromEntries(levels.map((l) => [l, r.minutes ? (r.minutes[l] ?? 0) : null])),
        }))}
        limit={31}
      />
    </figure>
  );
}

function Dose({ a, active, onActive }: { a: SpaceAnalysis } & Group) {
  const byDate = new Map(daysOf(a, "uv_index").map((d) => [d.date, d.dose_sed]));
  const rows = a.calendar.map(({ date }) => ({ date, sed: byDate.get(date) ?? null }));
  const sed = (v: number | null) =>
    v === null ? t("insights.noData") : t("insights.exposure.sed", { value: formatNumber(v, 1) });
  const row = active === null ? undefined : rows[active];
  return (
    <figure className="flex min-w-0 flex-col gap-1">
      <figcaption className="text-sm font-semibold text-fg">{t("insights.exposure.dose")}</figcaption>
      <p className="text-xs text-fg-3">{t("insights.exposure.doseNote")}</p>
      <StackedBars
        ariaLabel={t("insights.exposure.dose")}
        items={rows.map((r) => ({
          label: r.date.slice(8),
          segments: r.sed === null ? null : [{ value: r.sed, color: "var(--series-1)" }],
        }))}
        formatValue={(v) => formatNumber(v, 0)}
        active={active}
        onActive={onActive}
        detail={row ? `${f.day(row.date)}: ${sed(row.sed)}` : t("insights.profile.hoverHint")}
      />
      <ChartDataTable
        caption={t("insights.exposure.dose")}
        columns={[
          { key: "date", label: t("insights.variability.date"), format: (v) => f.day(String(v)) },
          { key: "sed", label: t("insights.exposure.dose"), format: (v) => sed(typeof v === "number" ? v : null) },
        ]}
        rows={rows}
        limit={31}
      />
    </figure>
  );
}

export function Exposure({ a }: { a: SpaceAnalysis }) {
  const [active, setActive] = useState<number | null>(null);
  const variables = ["uv_index", "heat_index"].filter((v) => has(a, v));
  return (
    <Block id="exposure" icon={SunMedium} title={t("insights.exposure.title")} hint={t("insights.exposure.hint")}>
      {variables.length ? (
        <div className="grid items-start gap-4 lg:grid-cols-2">
          {variables.map((v) => (
            <Categories key={v} a={a} variable={v} active={active} onActive={setActive} />
          ))}
          {has(a, "uv_index") ? <Dose a={a} active={active} onActive={setActive} /> : null}
        </div>
      ) : (
        <Note>{t("insights.exposure.none")}</Note>
      )}
    </Block>
  );
}
