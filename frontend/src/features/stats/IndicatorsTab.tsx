// Catálogo de indicadores del espacio (FE-46, IND-01 a 26 y 30): tabla densa con último valor, tendencia, completitud y
// semáforo de la meta (FE-86); al elegir uno se abre su definición, su evolución diaria y la comparación entre espacios.
// Solo se listan los de la audiencia del rol. Base: KpiGrid y la tabla de Comparacion del MVP.
import { ChevronRight, Search } from "lucide-react";
import { useMemo, useState } from "react";
import { useSearchParams } from "react-router";
import { Badge } from "../../components/ui/Badge";
import { Sparkline } from "../../charts/Sparkline";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { Me } from "../../api/types";
import { Module, ModuleNote } from "../../routes/panel/Module";
import type { IndicatorDefinition, Range } from "./api";
import { useDefinitions, useGoals, useIndicatorValues } from "./hooks";
import { IndicatorDetail } from "./IndicatorDetail";
import { formatValue, lastValue, LIGHT_KEY, LIGHT_TONE, meanCompleteness, percent, seriesOf } from "./model";
import { Empty, FIELD, LoadError, RowsSkeleton, TD, TH } from "./parts";

interface Props {
  spaceId: string;
  range: Range;
  role: Me["role"];
  spaces: { id: string; name: string }[];
  goals: boolean;
}

export function IndicatorsTab({ spaceId, range, role, spaces, goals }: Props) {
  const defs = useDefinitions();
  const valores = useIndicatorValues(spaceId, range);
  const metas = useGoals(spaceId, goals);
  const [params, setParams] = useSearchParams();
  const [busca, setBusca] = useState("");
  const visibles = useMemo(
    () => (defs.data ?? []).filter((d) => d.audience.includes(role as IndicatorDefinition["audience"][number])),
    [defs.data, role],
  );
  const filtrados = visibles.filter((d) =>
    d.name.toLocaleLowerCase("es").includes(busca.trim().toLocaleLowerCase("es")),
  );
  const elegido = visibles.find((d) => d.indicator_code === params.get("ind")) ?? null;
  const elegir = (code: string | null) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        if (code) n.set("ind", code);
        else n.delete("ind");
        return n;
      },
      { replace: true },
    );

  const datos = valores.data ?? [];
  let cuerpo;
  if (defs.status === "pending" || valores.status === "pending") cuerpo = <RowsSkeleton rows={8} />;
  else if (defs.status === "error" || valores.status === "error")
    cuerpo = <LoadError onRetry={() => void Promise.all([defs.refetch(), valores.refetch()])} />;
  else if (visibles.length === 0) cuerpo = <Empty />;
  else if (filtrados.length === 0) cuerpo = <ModuleNote title={t("stats.ind.noMatch")} />;
  else
    cuerpo = (
      <div
        className="-mx-2 overflow-x-auto rounded-inner focus-visible:outline-2 focus-visible:outline-accent"
        tabIndex={0}
        role="region"
        aria-label={t("stats.ind.table")}
      >
        <table className="w-full min-w-[38rem] text-sm">
          <caption className="sr-only">{t("stats.ind.table")}</caption>
          <thead>
            <tr className="border-b border-border">
              <th scope="col" className={TH}>
                {t("stats.ind.colName")}
              </th>
              <th scope="col" className={cn(TH, "text-right")}>
                {t("stats.ind.colValue")}
              </th>
              <th scope="col" className={TH}>
                <span className="sr-only">{t("stats.ind.colTrend")}</span>
              </th>
              <th scope="col" className={cn(TH, "text-right")}>
                {t("stats.ind.colCompleteness")}
              </th>
              {goals ? (
                <th scope="col" className={TH}>
                  {t("stats.ind.colGoal")}
                </th>
              ) : null}
            </tr>
          </thead>
          <tbody>
            {filtrados.map((d) => {
              const ultimo = d.available ? lastValue(datos, d.indicator_code) : null;
              const comp = d.available ? meanCompleteness(datos, d.indicator_code) : null;
              const meta = metas.data?.find((m) => m.indicator_code === d.indicator_code);
              const activo = elegido?.indicator_code === d.indicator_code;
              const cifra = ultimo ? formatValue(ultimo.value, d.unit) : null;
              return (
                <tr
                  key={d.indicator_code}
                  className={cn(
                    "border-b border-border transition-colors duration-(--dur-fast) last:border-b-0",
                    activo ? "bg-accent-soft" : "hover:bg-hover",
                  )}
                >
                  <th scope="row" className={cn(TD, "text-left font-normal")}>
                    <button
                      type="button"
                      aria-expanded={activo}
                      aria-controls="stats-ind-detail"
                      onClick={() => elegir(activo ? null : d.indicator_code)}
                      className="group flex w-full items-center gap-1.5 rounded-inner text-left text-fg"
                    >
                      <ChevronRight
                        size={14}
                        aria-hidden="true"
                        className={cn(
                          "shrink-0 text-fg-3 transition-transform duration-(--dur-fast)",
                          activo && "rotate-90",
                        )}
                      />
                      <span className="font-medium group-hover:underline">{d.name}</span>
                      {d.provisional ? (
                        <Badge tone="outline" dot={false}>
                          {t("stats.ind.provisional")}
                        </Badge>
                      ) : null}
                    </button>
                  </th>
                  <td className={cn(TD, "num text-right whitespace-nowrap")}>
                    {!d.available ? (
                      <span className="text-fg-3" title={t("stats.ind.unavailableHint")}>
                        {t("stats.ind.unavailable")}
                      </span>
                    ) : cifra ? (
                      <span className="text-fg">{cifra}</span>
                    ) : (
                      <span className="text-fg-3">{t("stats.noData")}</span>
                    )}
                  </td>
                  <td className={TD}>
                    <Sparkline values={seriesOf(datos, d.indicator_code).map((v) => v.value)} />
                  </td>
                  <td className={cn(TD, "num text-right text-fg-2")}>{comp === null ? "—" : percent(comp, 0)}</td>
                  {goals ? (
                    <td className={TD}>
                      {meta ? <Badge tone={LIGHT_TONE[meta.light]}>{t(LIGHT_KEY[meta.light])}</Badge> : null}
                    </td>
                  ) : null}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    );

  return (
    <div className="grid gap-(--gap) xl:grid-cols-[minmax(0,1fr)_26rem]">
      <Module
        title={t("stats.ind.table")}
        actions={
          <label className="relative flex items-center">
            <span className="sr-only">{t("stats.ind.search")}</span>
            <Search size={14} aria-hidden="true" className="pointer-events-none absolute left-2 text-fg-3" />
            <input
              type="search"
              value={busca}
              onChange={(e) => setBusca(e.target.value)}
              className={cn(FIELD, "w-48 pl-7 text-sm")}
            />
          </label>
        }
      >
        {cuerpo}
      </Module>
      <div id="stats-ind-detail" className="min-w-0">
        {elegido ? (
          <IndicatorDetail
            key={elegido.indicator_code}
            def={elegido}
            values={seriesOf(datos, elegido.indicator_code)}
            spaceId={spaceId}
            range={range}
            spaces={spaces}
          />
        ) : (
          <Module title={t("stats.ind.pick")}>
            <ModuleNote title={t("stats.ind.pick")} hint={t("stats.ind.pickHint")} />
          </Module>
        )}
      </div>
    </div>
  );
}
