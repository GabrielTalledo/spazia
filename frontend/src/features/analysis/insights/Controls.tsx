// Periodo (7, 28 días o rango de hasta 31), comparación con el periodo anterior y variables con su cobertura de datos.
import { SlidersVertical } from "lucide-react";
import type { ReactNode } from "react";
import { Checkbox } from "../../../components/ui/Checkbox";
import { t } from "../../../i18n";
import { Module } from "../../notifications/parts";
import { FIELD, Segmented } from "../../stats/parts";
import { coverage, previousRange, rangeError, type Range } from "./data";
import * as f from "./format";
import type { SpaceAnalysis } from "./types";

export type Period = "7" | "28" | "range";

interface Props {
  period: Period;
  onPeriod: (p: Period) => void;
  custom: Range;
  onCustom: (r: Range) => void;
  /** Periodo que se está mostrando. */
  range: Range;
  compare: boolean;
  onCompare: (v: boolean) => void;
  a?: SpaceAnalysis;
  hidden: ReadonlySet<string>;
  onToggle: (variable: string) => void;
  action?: ReactNode;
}

export function Controls(p: Props) {
  const error = p.period === "range" ? rangeError(p.custom) : null;
  const before = previousRange(p.range);
  return (
    <Module icon={SlidersVertical} title={t("insights.controls.title")} action={p.action}>
      <div className="flex flex-wrap items-end gap-3">
        <Segmented
          label={t("insights.controls.period")}
          value={p.period}
          onChange={p.onPeriod}
          options={(["7", "28", "range"] as const).map((v) => ({ value: v, label: t(`insights.controls.${v}`) }))}
        />
        {p.period === "range"
          ? (["from", "to"] as const).map((side) => (
              <label key={side} className="flex flex-col text-xs text-fg-2">
                {t(`insights.controls.${side}`)}
                <input
                  type="date"
                  className={`${FIELD} num`}
                  aria-invalid={error ? true : undefined}
                  value={p.custom[side]}
                  onChange={(e) => p.onCustom({ ...p.custom, [side]: e.target.value })}
                />
              </label>
            ))
          : null}
        <label className="flex min-h-(--control-h) items-center gap-2 text-sm text-fg">
          <Checkbox checked={p.compare} onCheckedChange={(v) => p.onCompare(v === true)} />
          {t("insights.controls.compare")}
        </label>
      </div>
      {error ? (
        <p role="alert" className="text-sm text-critical">
          {t(`insights.controls.${error}`)}
        </p>
      ) : null}
      <p className="num text-xs text-fg-2">
        {t("insights.controls.showing", { from: f.day(p.range.from), to: f.day(p.range.to) })}
        {p.compare ? `. ${t("insights.controls.previous", { from: f.day(before.from), to: f.day(before.to) })}` : ""}
      </p>
      {p.a?.variables.length ? (
        <fieldset className="flex flex-wrap gap-x-4 gap-y-1">
          <legend className="sr-only">{t("insights.controls.variables")}</legend>
          {p.a.variables.map(({ code }) => {
            const share = coverage(p.a!, code);
            return (
              <label key={code} className="flex min-h-8 items-center gap-2 text-sm text-fg">
                <Checkbox checked={!p.hidden.has(code)} onCheckedChange={() => p.onToggle(code)} />
                <span>
                  {f.variable(code)}{" "}
                  <span className="num text-xs text-fg-3">
                    {share === null
                      ? t("insights.controls.noCoverage")
                      : t("insights.controls.coverage", { share: f.percent(share) })}
                  </span>
                </span>
              </label>
            );
          })}
        </fieldset>
      ) : null}
    </Module>
  );
}
