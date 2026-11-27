// Barra del periodo (FE-46, RNF-05): atajos de 24 h a 90 días o fechas propias, guardados en la URL para compartir la vista,
// y la resolución automática que aplicará el servidor. Base: preajustes de rango de ExportBoard del MVP.
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { autoGranularity, granularityKey, RANGES, type RangeKey } from "./model";
import { FIELD, Segmented } from "./parts";
import type { Range } from "./api";

const fecha = (iso: string) => {
  const d = new Date(iso);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
};

interface Props {
  range: Range & { key: RangeKey };
  onPreset: (k: (typeof RANGES)[number]) => void;
  onCustom: (from: string, to: string) => void;
}

export function RangeBar({ range, onPreset, onCustom }: Props) {
  const [desde, setDesde] = useState(() => fecha(range.from));
  const [hasta, setHasta] = useState(() => fecha(new Date(Date.parse(range.to) - 1).toISOString()));
  const invalido = Boolean(desde && hasta && hasta < desde);
  const g = granularityKey(autoGranularity(range));

  const aplicar = (e: FormEvent) => {
    e.preventDefault();
    if (!invalido && desde && hasta) onCustom(desde, hasta);
  };

  return (
    <div className="flex flex-wrap items-end gap-x-4 gap-y-2 rounded-card border border-border bg-surface p-(--pad-card)">
      <div className="flex flex-col gap-1">
        <span className="text-xs font-medium text-fg-2" id="stats-range-label">
          {t("stats.range.label")}
        </span>
        <Segmented
          label={t("stats.range.label")}
          value={range.key === "custom" ? ("" as (typeof RANGES)[number]) : range.key}
          options={RANGES.map((r) => ({ value: r, label: t(`stats.range.${r}`) }))}
          onChange={onPreset}
        />
      </div>
      <form onSubmit={aplicar} className="flex flex-wrap items-end gap-2" noValidate>
        <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
          {t("stats.range.from")}
          <input
            type="date"
            value={desde}
            onChange={(e) => setDesde(e.target.value)}
            className={FIELD}
            aria-invalid={invalido || undefined}
          />
        </label>
        <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
          {t("stats.range.to")}
          <input
            type="date"
            value={hasta}
            onChange={(e) => setHasta(e.target.value)}
            className={FIELD}
            aria-invalid={invalido || undefined}
            aria-describedby={invalido ? "stats-range-err" : undefined}
          />
        </label>
        <Button type="submit" variant={range.key === "custom" ? "default" : "outline"} disabled={invalido}>
          {t("stats.range.apply")}
        </Button>
      </form>
      <p className="num ml-auto text-xs text-fg-2" aria-live="polite">
        {g ? t("stats.range.resolution", { g: t(g) }) : null}
      </p>
      {invalido ? (
        <p id="stats-range-err" className="w-full text-xs text-critical-fg">
          {t("stats.range.invalid")}
        </p>
      ) : null}
    </div>
  );
}
