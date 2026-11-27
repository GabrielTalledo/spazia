// Exportación CSV y Excel (FE-48, ADR-0015): conjunto de datos, formato y resolución para el periodo elegido; la descarga
// usa el nombre que propone el servidor y un rechazo por periodo o resolución fuera de rango se explica en claro.
// Base: ExportBoard del MVP (descarga con enlace temporal, errores visibles), ampliado a cinco conjuntos y dos formatos.
import { Download } from "lucide-react";
import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import { ApiError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { Module } from "../../routes/panel/Module";
import { downloadExport, type ExportDataset, type ExportFormat, type Granularity, type Range } from "./api";
import { autoGranularity, formatWhen } from "./model";
import { Callout, FIELD, Segmented } from "./parts";

const DATASETS: ExportDataset[] = ["readings", "occupancy", "reservations", "alerts", "indicators"];
const CON_RESOLUCION: ExportDataset[] = ["readings", "occupancy"];

export function ExportTab({ spaceId, range }: { spaceId: string; range: Range }) {
  const [dataset, setDataset] = useState<ExportDataset>("readings");
  const [format, setFormat] = useState<ExportFormat>("csv");
  const [gran, setGran] = useState<Granularity>(() => autoGranularity(range));
  const usaResolucion = CON_RESOLUCION.includes(dataset);
  const descarga = useMutation({
    mutationFn: () =>
      downloadExport(spaceId, { dataset, format, ...range, granularity: usaResolucion ? gran : undefined }),
    onSuccess: ({ blob, name }) => {
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = name;
      document.body.append(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 1000);
    },
  });
  const cambiar =
    <T,>(set: (v: T) => void) =>
    (v: T) => {
      descarga.reset();
      set(v);
    };
  const tooLarge = descarga.error instanceof ApiError && descarga.error.status === 422;

  return (
    <Module title={t("stats.exp.title")}>
      <p className="text-sm text-fg-2">{t("stats.exp.hint")}</p>
      <p className="num text-xs text-fg-2">
        {t("stats.exp.period", { from: formatWhen(range.from), to: formatWhen(range.to) })}
      </p>
      <form
        className="flex flex-col gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          descarga.mutate();
        }}
      >
        <fieldset className="flex flex-col gap-1">
          <legend className="mb-1 text-xs font-medium text-fg-2">{t("stats.exp.dataset")}</legend>
          <Segmented
            label={t("stats.exp.dataset")}
            value={dataset}
            onChange={cambiar(setDataset)}
            options={DATASETS.map((d) => ({ value: d, label: t(`stats.exp.ds.${d}` as Key) }))}
          />
        </fieldset>
        <div className="flex flex-wrap items-end gap-4">
          <fieldset className="flex flex-col gap-1">
            <legend className="mb-1 text-xs font-medium text-fg-2">{t("stats.exp.format")}</legend>
            <Segmented
              label={t("stats.exp.format")}
              value={format}
              onChange={cambiar(setFormat)}
              options={[
                { value: "csv", label: t("stats.exp.csv") },
                { value: "xlsx", label: t("stats.exp.xlsx") },
              ]}
            />
          </fieldset>
          {usaResolucion ? (
            <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
              {t("stats.exp.granularity")}
              <select value={gran} onChange={(e) => cambiar(setGran)(e.target.value as Granularity)} className={FIELD}>
                <option value="minute">{t("stats.gran.minute")}</option>
                <option value="hour">{t("stats.gran.hour")}</option>
                <option value="day">{t("stats.gran.day")}</option>
              </select>
            </label>
          ) : null}
          <Button type="submit" disabled={descarga.isPending}>
            <Download
              size={14}
              aria-hidden="true"
              className={descarga.isPending ? "motion-safe:animate-pulse" : undefined}
            />
            {descarga.isPending ? t("stats.exp.working") : t("stats.exp.download")}
          </Button>
        </div>
      </form>
      {descarga.isSuccess ? <Callout kind="ok">{t("stats.exp.done", { file: descarga.data.name })}</Callout> : null}
      {descarga.isError ? (
        <Callout kind="error">{t(tooLarge ? "stats.exp.tooLarge" : "stats.exp.error")}</Callout>
      ) : null}
    </Module>
  );
}
