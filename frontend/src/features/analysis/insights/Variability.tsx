// Variabilidad: mínimo, media y máximo de cada día, amplitud, cambios de categoría y saltos por día y semana, y punto
// de rocío calculado. Los gráficos comparten el cursor del día.
import { Activity } from "lucide-react";
import { useState } from "react";
import { BandChart } from "../../../charts/BandChart";
import { ChartDataTable } from "../../../charts/ChartDataTable";
import { t } from "../../../i18n";
import { addDays } from "../../bookings/model";
import { Block, Note } from "./Block";
import { daysOf, dewDays, dowOf, has, unitOf } from "./data";
import * as f from "./format";
import type { SpaceAnalysis } from "./types";

const VARIABLES = ["temperature", "relative_humidity", "uv_index", "heat_index"];

interface Row {
  date: string;
  min: number | null;
  mean: number | null;
  max: number | null;
  changes: number | null;
  jumps: number | null;
}

function rowsOf(a: SpaceAnalysis, code: string): Row[] {
  const byDate = new Map(daysOf(a, code).map((d) => [d.date, d]));
  return a.calendar.map(({ date }) => {
    const d = byDate.get(date);
    const seen = Boolean(d?.minutes);
    return {
      date,
      min: seen ? d!.min : null,
      mean: seen ? d!.mean : null,
      max: seen ? d!.max : null,
      changes: seen ? (d!.category_changes ?? null) : null,
      jumps: seen ? (d!.jumps ?? null) : null,
    };
  });
}

/** Suma por semana (desde el lunes) de cambios y saltos; nula si ningún día de la semana tiene dato. */
function weeks(rows: Row[]) {
  const out = new Map<string, { changes: number | null; jumps: number | null }>();
  for (const r of rows) {
    const monday = addDays(r.date, -dowOf(r.date));
    const w = out.get(monday) ?? { changes: null, jumps: null };
    if (r.changes !== null) w.changes = (w.changes ?? 0) + r.changes;
    if (r.jumps !== null) w.jumps = (w.jumps ?? 0) + r.jumps;
    out.set(monday, w);
  }
  return [...out].map(([monday, w]) => ({ monday, ...w }));
}

interface ChartProps {
  title: string;
  code: string;
  rows: { date: string; min: number | null; mean: number | null; max: number | null }[];
  active: number | null;
  onActive: (i: number | null) => void;
}

function Daily({ title, code, rows, active, onActive }: ChartProps) {
  const mark = active === null ? undefined : rows[active];
  const detail = !mark
    ? t("insights.profile.hoverHint")
    : mark.mean === null
      ? `${f.day(mark.date)}: ${t("insights.noData")}`
      : t("insights.variability.detail", {
          date: f.day(mark.date),
          min: f.amount(mark.min, code),
          mean: f.amount(mark.mean, code),
          max: f.amount(mark.max, code),
        });
  return (
    <BandChart
      width={420}
      height={180}
      ariaLabel={title}
      points={rows.map((r) => ({ label: r.date.slice(8), p10: r.min, p50: r.mean, p90: r.max }))}
      formatValue={(v) => String(Math.round(v * 10) / 10)}
      active={active}
      onActive={onActive}
      detail={detail}
    />
  );
}

export function Variability({ a }: { a: SpaceAnalysis }) {
  const [active, setActive] = useState<number | null>(null);
  const codes = VARIABLES.filter((v) => has(a, v));
  const dew = has(a, "temperature") && has(a, "relative_humidity") ? dewDays(a) : null;
  const count = (v: number | null) => (v === null ? t("insights.noData") : String(v));
  return (
    <Block
      id="variability"
      icon={Activity}
      title={t("insights.variability.title")}
      hint={t("insights.variability.hint")}
      a={a}
      uses={["jump_temperature", "jump_humidity", "jump_uv"]}
    >
      {codes.length ? (
        <div className="grid items-start gap-4 md:grid-cols-2">
          {codes.map((code) => {
            const rows = rowsOf(a, code);
            const title = t("insights.variability.label", { variable: f.variable(code) });
            return (
              <figure key={code} className="flex min-w-0 flex-col gap-1">
                <figcaption className="text-sm font-semibold text-fg">
                  {title} {unitOf(a, code) ? `(${unitOf(a, code)})` : ""}
                </figcaption>
                {rows.every((r) => r.mean === null) ? (
                  <Note>{t("insights.profile.none")}</Note>
                ) : (
                  <Daily title={title} code={code} rows={rows} active={active} onActive={setActive} />
                )}
                <ChartDataTable
                  caption={t("insights.variability.table", { variable: f.variable(code) })}
                  columns={[
                    { key: "date", label: t("insights.variability.date"), format: (v) => f.day(String(v)) },
                    {
                      key: "max",
                      label: t("insights.variability.amplitude"),
                      format: (_, r) =>
                        r.max === null || r.min === null ? t("insights.noData") : f.amount(r.max - r.min, code),
                    },
                    {
                      key: "changes",
                      label: t("insights.variability.changes"),
                      format: (v) => count(v as number | null),
                    },
                    { key: "jumps", label: t("insights.variability.jumps"), format: (v) => count(v as number | null) },
                  ]}
                  rows={rows}
                  limit={31}
                />
                <ul className="num grid gap-0.5 text-xs text-fg-2">
                  {weeks(rows).map((w) => (
                    <li key={w.monday}>
                      {[
                        t("insights.variability.week", { date: f.day(w.monday) }),
                        `${t("insights.variability.changes")}: ${count(w.changes)}`,
                        `${t("insights.variability.jumps")}: ${count(w.jumps)}`,
                      ].join(" · ")}
                    </li>
                  ))}
                </ul>
              </figure>
            );
          })}
          {dew ? (
            <figure className="flex min-w-0 flex-col gap-1">
              <figcaption>
                <p className="text-sm font-semibold text-fg">{`${t("insights.variability.dew")} (°C)`}</p>
                <p className="text-xs text-fg-3">{t("insights.variability.dewNote")}</p>
              </figcaption>
              {dew.every((r) => r.mean === null) ? (
                <Note>{t("insights.profile.none")}</Note>
              ) : (
                <Daily
                  title={t("insights.variability.dew")}
                  code="temperature"
                  rows={dew}
                  active={active}
                  onActive={setActive}
                />
              )}
              <ChartDataTable
                caption={t("insights.variability.dew")}
                columns={[
                  { key: "date", label: t("insights.variability.date"), format: (v) => f.day(String(v)) },
                  {
                    key: "mean",
                    label: t("insights.variability.dew"),
                    format: (v) => f.amount(v as number | null, "temperature"),
                  },
                ]}
                rows={dew}
                limit={31}
              />
            </figure>
          ) : null}
        </div>
      ) : (
        <Note>{t("insights.noneSelected")}</Note>
      )}
    </Block>
  );
}
