// Ocupación por día de la semana y hora, filtrable por condición, y cuánto del tiempo ocupado coincidió con cada
// condición alta.
import { Users } from "lucide-react";
import { useState } from "react";
import { Heatmap } from "../../../charts/Heatmap";
import { t } from "../../../i18n";
import { NativeSelect } from "../../spaces/NativeSelect";
import { TD, TH } from "../../stats/parts";
import { Block, Note } from "./Block";
import { has, occupancyGrid } from "./data";
import * as f from "./format";
import { CONDITION_VARIABLE, CONDITIONS, type Condition, type SpaceAnalysis } from "./types";

function peakOf(rows: (number | null)[][]) {
  let best: { row: number; hour: number; value: number } | null = null;
  rows.forEach((cells, row) =>
    cells.forEach((value, hour) => {
      if (value !== null && value > 0 && (!best || value > best.value)) best = { row, hour, value };
    }),
  );
  return best as { row: number; hour: number; value: number } | null;
}

function Grid({ a, condition }: { a: SpaceAnalysis; condition?: Condition }) {
  const rows = occupancyGrid(a, condition);
  const open = a.calendar.flatMap((c) => c.open_hours);
  const seen = rows.flatMap((cells) => cells.flatMap((v, h) => (v === null ? [] : [h])));
  if (!seen.length) return <Note>{t("insights.occupancy.none")}</Note>;
  const hours = [...new Set([...open, ...seen])].sort((x, y) => x - y);
  const peak = peakOf(rows);
  const most = peak?.value ?? 1;
  const people = (v: number | null) => f.amount(v, "occupancy");
  return (
    <>
      <Heatmap
        hours={hours}
        rows={rows}
        rowLabels={rows.map((_, d) => f.weekday(d).slice(0, 3))}
        rowTitles={rows.map((_, d) => f.weekday(d))}
        intensity={(v) => v / most}
        peak={peak}
        ariaLabel={t("insights.occupancy.label")}
        describe={(row, hour, value) =>
          t("insights.occupancy.cell", { day: f.weekday(row), span: f.hourSpan(hour), value: people(value) })
        }
        legend={{ low: people(0), high: people(most), noData: t("insights.noData") }}
      />
      {peak ? (
        <p className="num text-sm text-fg">
          {t("insights.occupancy.peak", {
            day: f.weekday(peak.row),
            span: f.hourSpan(peak.hour),
            value: people(peak.value),
          })}
        </p>
      ) : null}
    </>
  );
}

export function Occupancy({ a }: { a: SpaceAnalysis }) {
  const [chosen, setChosen] = useState("");
  const options = CONDITIONS.filter((c) => has(a, CONDITION_VARIABLE[c]));
  const condition = options.find((c) => c === chosen);
  return (
    <Block
      id="occupancy"
      icon={Users}
      title={t("insights.occupancy.title")}
      hint={t("insights.occupancy.hint")}
      a={a}
      uses={["uv", "temperature", "heat_index", "humidity"]}
    >
      {has(a, "occupancy") ? (
        <>
          {options.length ? (
            <label className="flex flex-wrap items-center gap-2 text-sm text-fg-2">
              {t("insights.occupancy.filter")}
              <NativeSelect className="w-56" value={condition ?? ""} onChange={(e) => setChosen(e.target.value)}>
                <option value="">{t("insights.occupancy.any")}</option>
                {options.map((c) => (
                  <option key={c} value={c}>
                    {f.kindName(c)}
                  </option>
                ))}
              </NativeSelect>
            </label>
          ) : null}
          <Grid a={a} condition={condition} />
          {a.occupancy_conditions.length ? (
            <div role="region" aria-label={t("insights.occupancy.condition")} tabIndex={0} className="overflow-x-auto">
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr>
                    {(["condition", "share", "mean", "max"] as const).map((k) => (
                      <th key={k} scope="col" className={TH}>
                        {t(`insights.occupancy.${k}`)}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {a.occupancy_conditions.map((c) => (
                    <tr key={c.kind}>
                      <th scope="row" className={`${TD} font-medium first-letter:uppercase`}>
                        {f.kindName(c.kind)}
                      </th>
                      <td className={`${TD} num`}>
                        {c.occupied_minutes
                          ? `${f.percent(c.high_minutes / c.occupied_minutes)} (${f.duration(c.high_minutes)})`
                          : t("insights.noData")}
                      </td>
                      <td className={`${TD} num`}>{f.amount(c.people_mean, "occupancy", 1)}</td>
                      <td className={`${TD} num`}>{f.amount(c.people_max, "occupancy")}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : null}
        </>
      ) : (
        <Note>{t("insights.occupancy.off")}</Note>
      )}
    </Block>
  );
}
