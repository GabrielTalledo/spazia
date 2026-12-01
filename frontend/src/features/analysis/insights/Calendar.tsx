// Calendario del periodo: cada día con su categoría máxima (color siempre con texto) para la variable elegida.
import { CalendarDays } from "lucide-react";
import { useState } from "react";
import { t } from "../../../i18n";
import { Segmented } from "../../stats/parts";
import { Block, Note } from "./Block";
import { daysOf, dowOf, has } from "./data";
import * as f from "./format";
import { levelColors, topLevel } from "./scales";
import type { SpaceAnalysis } from "./types";

const VARIABLES = ["uv_index", "heat_index", "temperature", "relative_humidity", "occupancy"];

export function Calendar({ a }: { a: SpaceAnalysis }) {
  const options = VARIABLES.filter((v) => has(a, v));
  const [chosen, setChosen] = useState("");
  const variable = options.includes(chosen) ? chosen : options[0];
  const days = new Map(daysOf(a, variable ?? "").map((d) => [d.date, d]));
  const most = Math.max(1, ...[...days.values()].map((d) => d.max ?? 0));
  const first = a.calendar[0]?.date;

  const content = (date: string) => {
    const d = days.get(date);
    if (!d || !d.minutes || !variable) return null;
    if (variable === "occupancy") {
      if (d.max === null) return null;
      const share = Math.round(10 + (35 * d.max) / most);
      return {
        text: f.amount(d.max, variable),
        style: { background: `color-mix(in oklab, var(--series-1) ${share}%, var(--surface))` },
      };
    }
    const level = topLevel(variable, d.categories ?? []);
    if (!level) return null;
    const { bg, fg } = levelColors(variable, level);
    return { text: f.levelName(variable, level), style: { background: bg, color: fg } };
  };

  return (
    <Block id="calendar" icon={CalendarDays} title={t("insights.calendar.title")} hint={t("insights.calendar.hint")}>
      {variable && first ? (
        <>
          {options.length > 1 ? (
            <Segmented
              label={t("insights.calendar.variable")}
              value={variable}
              onChange={setChosen}
              options={options.map((v) => ({ value: v, label: f.variable(v) }))}
            />
          ) : null}
          <div
            role="group"
            aria-label={t("insights.calendar.title")}
            tabIndex={0}
            className="overflow-x-auto rounded-inner p-0.5"
          >
            <ul className="grid min-w-[34rem] grid-cols-7 gap-1">
              {Array.from({ length: 7 }, (_, dow) => (
                <li key={`h${dow}`} aria-hidden="true" className="text-center text-xs text-fg-3">
                  {f.weekday(dow).slice(0, 3)}
                </li>
              ))}
              {Array.from({ length: dowOf(first) }, (_, i) => (
                <li key={`e${i}`} aria-hidden="true" />
              ))}
              {a.calendar.map(({ date }) => {
                const cell = content(date);
                const text = cell?.text ?? t("insights.noData");
                return (
                  <li
                    key={date}
                    style={cell?.style}
                    className={`flex min-h-14 min-w-0 flex-col rounded-inner px-1 py-0.5 ${cell ? "" : "border border-dashed border-border-strong bg-sunken text-fg-3"}`}
                  >
                    <span aria-hidden="true" className="num text-xs">
                      {Number(date.slice(8))}
                    </span>
                    <span aria-hidden="true" className="text-[11px] leading-tight font-medium">
                      {text}
                    </span>
                    <span className="sr-only">{t("insights.calendar.cell", { date: f.day(date), value: text })}</span>
                  </li>
                );
              })}
            </ul>
          </div>
        </>
      ) : (
        <Note>{t("insights.noneSelected")}</Note>
      )}
    </Block>
  );
}
