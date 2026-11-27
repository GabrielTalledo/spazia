// Detalle de un indicador (FE-46): definición visible (fuente, cálculo, resolución, gráfico y decisión que apoya), aviso de
// «en validación» o de falta de origen, evolución diaria con su tabla y comparación entre espacios. Base: popover de
// definiciones de Comparacion del MVP, convertido en panel lateral fijo para leerlo junto a la tabla.
import { Badge } from "../../components/ui/Badge";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { BandChart } from "../../charts/BandChart";
import { t } from "../../i18n";
import { Module, ModuleNote } from "../../routes/panel/Module";
import type { IndicatorDefinition, IndicatorValue, Range } from "./api";
import { Comparison } from "./Comparison";
import { formatValue, granularityKey, percent } from "./model";
import { Callout } from "./parts";

interface Props {
  def: IndicatorDefinition;
  values: IndicatorValue[];
  spaceId: string;
  range: Range;
  spaces: { id: string; name: string }[];
}

const DIA = new Intl.DateTimeFormat("es-PE", { day: "numeric", month: "short", timeZone: "UTC" });
const dia = (d: string) => DIA.format(Date.parse(`${d}T12:00:00Z`));

export function IndicatorDetail({ def, values, spaceId, range, spaces }: Props) {
  const g = granularityKey(def.granularity);
  const filas: [string, string][] = [
    [t("stats.ind.source"), def.source],
    [t("stats.ind.operation"), def.operation],
    [t("stats.ind.granularity"), g ? t(g) : def.granularity],
    [t("stats.ind.decision"), def.decision],
  ];
  if (def.unit) filas.push([t("stats.ind.unit"), def.unit]);
  const conValor = values.some((v) => v.value !== null);
  const fmt = (v: number) => formatValue(v, null) ?? "";

  return (
    <div className="flex flex-col gap-(--gap) motion-fade">
      <Module
        title={def.name}
        actions={
          def.provisional ? (
            <Badge tone="warn" dot={false}>
              {t("stats.ind.provisional")}
            </Badge>
          ) : undefined
        }
      >
        {!def.available ? (
          <Callout kind="info">
            <p className="font-medium">{t("stats.ind.unavailable")}</p>
            <p>{t("stats.ind.unavailableHint")}</p>
          </Callout>
        ) : null}
        <dl className="grid grid-cols-[7.5rem_1fr] gap-x-3 gap-y-1.5 text-sm">
          {filas.map(([k, v]) => (
            <div key={k} className="contents">
              <dt className="text-fg-2">{k}</dt>
              <dd className="text-fg">{v}</dd>
            </div>
          ))}
        </dl>
      </Module>

      {def.available ? (
        <Module title={t("stats.ind.daily")}>
          {conValor ? (
            <>
              <BandChart
                ariaLabel={t("stats.ind.dailyAria", { name: def.name })}
                height={160}
                formatValue={fmt}
                points={values.map((v) => ({ label: dia(v.day), p10: null, p50: v.value, p90: null }))}
              />
              <ChartDataTable
                caption={t("stats.ind.dailyAria", { name: def.name })}
                rows={values}
                columns={[
                  { key: "day", label: t("stats.ind.colDay"), format: (v) => dia(String(v)) },
                  {
                    key: "value",
                    label: t("stats.ind.colValueDay"),
                    format: (v) => formatValue(v as number | null, def.unit) ?? t("stats.noData"),
                  },
                  {
                    key: "completeness",
                    label: t("stats.ind.colCompleteness"),
                    format: (v) => percent(Number(v), 0),
                  },
                ]}
              />
            </>
          ) : (
            <ModuleNote title={t("stats.ind.noDays")} hint={t("stats.empty.hint")} />
          )}
        </Module>
      ) : null}

      {def.available ? <Comparison def={def} spaceId={spaceId} range={range} spaces={spaces} /> : null}
    </div>
  );
}
