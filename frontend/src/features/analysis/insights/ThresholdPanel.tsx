// Umbrales del análisis por espacio: origen de cada uno (referencia, regla de alerta o personalizado), sin tocar las
// reglas de alerta. Guardar recalcula episodios, días destacados y hallazgos.
import { SlidersHorizontal } from "lucide-react";
import { useState, type FormEvent } from "react";
import { ProblemError } from "../../../api/http";
import { Button } from "../../../components/ui/Button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "../../../components/ui/Dialog";
import { t, type Key } from "../../../i18n";
import { NativeSelect } from "../../spaces/NativeSelect";
import { FIELD } from "../../stats/parts";
import { useSaveThresholds } from "./api";
import { has } from "./data";
import * as f from "./format";
import { THRESHOLD_VARIABLE } from "./scales";
import type { SpaceAnalysis, Threshold, ThresholdChange, ThresholdKey, ThresholdSource } from "./types";

type Draft = Record<string, { source: ThresholdSource; value: string }>;

const draftOf = (list: Threshold[]): Draft =>
  Object.fromEntries(list.map((th) => [th.key, { source: th.source, value: String(th.value) }]));

const origin = (key: ThresholdKey) =>
  t(
    (key === "uv" || key === "heat_index" || key === "humidity"
      ? `insights.threshold.origin.${f.camel(key)}`
      : "insights.threshold.origin.assumed") as Key,
  );

function Form({ a, spaceId }: { a: SpaceAnalysis; spaceId: string }) {
  const list = a.thresholds.filter((th) => has(a, THRESHOLD_VARIABLE[th.key]));
  const [draft, setDraft] = useState(() => draftOf(list));
  const [invalid, setInvalid] = useState<string[]>([]);
  const save = useSaveThresholds(spaceId);
  const set = (key: string, change: Partial<Draft[string]>) =>
    setDraft((d) => ({ ...d, [key]: { ...d[key]!, ...change } }));

  const send = (items: ThresholdChange[]) => save.mutate(items);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const wrong: string[] = [];
    const items = list.map(({ key }): ThresholdChange => {
      const { source, value } = draft[key]!;
      if (source !== "custom") return { key, source };
      const number = Number(value.replace(",", "."));
      if (!value.trim() || !Number.isFinite(number)) wrong.push(key);
      return { key, source, value: number };
    });
    setInvalid(wrong);
    if (!wrong.length) send(items);
  };
  const reset = () => {
    setInvalid([]);
    setDraft(
      Object.fromEntries(list.map((th) => [th.key, { source: "reference", value: String(th.reference_value) }])),
    );
    send(list.map(({ key }) => ({ key, source: "reference" })));
  };
  const problem = save.error instanceof ProblemError ? save.error.problem.detail : undefined;

  return (
    <form onSubmit={submit} noValidate className="flex flex-col gap-3">
      {list.map((th) => {
        const { source, value } = draft[th.key]!;
        const name = t(`insights.criterion.${f.camel(th.key)}` as Key);
        const code = THRESHOLD_VARIABLE[th.key];
        const wrong = invalid.includes(th.key);
        return (
          <fieldset key={th.key} className="flex flex-col gap-1">
            <legend className="text-sm font-medium text-fg">{name}</legend>
            <div className="flex flex-wrap gap-2">
              <NativeSelect
                className="w-44"
                aria-label={t("insights.threshold.source", { name })}
                value={source}
                onChange={(e) => set(th.key, { source: e.target.value as ThresholdSource })}
              >
                {(["reference", "alert_rule", "custom"] as const)
                  .filter((s) => s !== "alert_rule" || th.alert_rule_value !== null)
                  .map((s) => (
                    <option key={s} value={s}>
                      {t(`insights.source.${f.camel(s)}` as Key)}
                    </option>
                  ))}
              </NativeSelect>
              {source === "custom" ? (
                <input
                  className={`${FIELD} num w-28`}
                  inputMode="decimal"
                  aria-label={t("insights.threshold.value", { name })}
                  aria-invalid={wrong || undefined}
                  value={value}
                  onChange={(e) => set(th.key, { value: e.target.value })}
                />
              ) : null}
            </div>
            <p className="num text-xs text-fg-3">
              {t("insights.threshold.reference", { value: f.amount(th.reference_value, code), origin: origin(th.key) })}
              {th.alert_rule_value === null
                ? ""
                : ` ${t("insights.threshold.rule", { value: f.amount(th.alert_rule_value, code) })}`}
            </p>
            {wrong ? <p className="text-xs text-critical">{t("insights.threshold.invalid")}</p> : null}
          </fieldset>
        );
      })}
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={save.isPending}>
          {t("insights.threshold.save")}
        </Button>
        <Button type="button" variant="ghost" disabled={save.isPending} onClick={reset}>
          {t("insights.threshold.reset")}
        </Button>
      </div>
      {save.isError ? (
        <p role="alert" className="text-sm text-critical">
          {problem ?? t("insights.threshold.error")}
        </p>
      ) : null}
      <p role="status" className="text-sm text-fg-2">
        {save.isSuccess ? t("insights.threshold.saved") : ""}
      </p>
    </form>
  );
}

export function ThresholdPanel({ a, spaceId }: { a: SpaceAnalysis; spaceId: string }) {
  return (
    <Dialog>
      <DialogTrigger asChild>
        <Button variant="ghost">
          <SlidersHorizontal size={14} aria-hidden="true" />
          {t("insights.threshold.open")}
        </Button>
      </DialogTrigger>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("insights.threshold.title")}</DialogTitle>
          <DialogDescription>{t("insights.threshold.help")}</DialogDescription>
        </DialogHeader>
        <Form a={a} spaceId={spaceId} />
      </DialogContent>
    </Dialog>
  );
}
