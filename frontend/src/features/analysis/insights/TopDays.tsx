// Los tres días destacados de cada tipo: hora del extremo, tiempo sobre el umbral, racha y ocupación. «Más fríos» y
// «Menor UV» solo comparan días con datos suficientes.
import { Trophy } from "lucide-react";
import { t, type Key } from "../../../i18n";
import { Block, Note } from "./Block";
import { daysOf, has, isSufficient } from "./data";
import * as f from "./format";
import type { Day, SpaceAnalysis } from "./types";

const LISTS = [
  { id: "hot", variable: "temperature", pick: "max", ascending: false },
  { id: "cold", variable: "temperature", pick: "min", ascending: true },
  { id: "uvHigh", variable: "uv_index", pick: "max", ascending: false },
  { id: "uvLow", variable: "uv_index", pick: "max", ascending: true },
  { id: "busy", variable: "occupancy", pick: "max", ascending: false },
  { id: "humid", variable: "relative_humidity", pick: "max", ascending: false },
] as const;

type ListSpec = (typeof LISTS)[number];

function top(a: SpaceAnalysis, list: ListSpec): Day[] {
  const sign = list.ascending ? 1 : -1;
  return daysOf(a, list.variable)
    .filter((d) => d[list.pick] !== null && (!list.ascending || isSufficient(d)))
    .sort((x, y) => sign * (x[list.pick]! - y[list.pick]!) || sign * ((x.mean ?? 0) - (y.mean ?? 0)))
    .slice(0, 3);
}

function Entry({ a, d, list }: { a: SpaceAnalysis; d: Day; list: ListSpec }) {
  const at = list.pick === "min" ? d.min_at : d.max_at;
  const people = daysOf(a, "occupancy").find((x) => x.date === d.date)?.max;
  return (
    <li className="rounded-control bg-sunken px-2 py-1.5">
      <p className="num flex flex-wrap items-baseline justify-between gap-x-2 text-sm">
        <span className="font-medium text-fg">{f.day(d.date)}</span>
        <span className="text-fg">
          {at
            ? t("insights.days.peak", { value: f.amount(d[list.pick], list.variable), time: f.clock(at, a.timezone) })
            : f.amount(d[list.pick], list.variable)}
        </span>
      </p>
      {d.minutes_above !== null && d.minutes_above !== undefined && list.variable !== "occupancy" ? (
        <p className="num text-xs text-fg-2">
          {t("insights.days.above", {
            total: f.duration(d.minutes_above),
            run: f.duration(d.longest_run_minutes ?? 0),
          })}
        </p>
      ) : null}
      {list.variable !== "occupancy" && has(a, "occupancy") ? (
        <p className="num text-xs text-fg-3">
          {t("insights.days.occupancy", { value: f.amount(people, "occupancy") })}
        </p>
      ) : null}
    </li>
  );
}

export function TopDays({ a }: { a: SpaceAnalysis }) {
  const lists = LISTS.filter((l) => has(a, l.variable));
  return (
    <Block id="days" icon={Trophy} title={t("insights.days.title")} a={a} uses={["uv", "temperature", "humidity"]}>
      {lists.length ? (
        <div className="grid gap-3 md:grid-cols-2 xl:grid-cols-3">
          {lists.map((list) => {
            const days = top(a, list);
            return (
              <section key={list.id} className="flex min-w-0 flex-col gap-1">
                <h3 className="text-sm font-semibold text-fg">{t(`insights.days.${list.id}` as Key)}</h3>
                {days.length ? (
                  <ol className="grid gap-1">
                    {days.map((d) => (
                      <Entry key={d.date} a={a} d={d} list={list} />
                    ))}
                  </ol>
                ) : (
                  <Note>{t("insights.days.none")}</Note>
                )}
              </section>
            );
          })}
        </div>
      ) : (
        <Note>{t("insights.noneSelected")}</Note>
      )}
      <p className="text-xs text-fg-3">{t("insights.days.note")}</p>
    </Block>
  );
}
