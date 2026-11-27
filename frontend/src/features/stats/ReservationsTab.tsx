// Estadísticas de reservas (FE-111, IND-13 a 18) y reserva frente a uso (FE-12): total y conteo por estado y por día de la
// semana, indicadores con su nombre del catálogo, semana a semana horas reservadas contra horas con uso e inasistencias, y
// el uso medido de cada reserva con «Cargar más». Base: tarjetas de cifras y tablas de features/estadisticas del MVP.
import { BarList } from "../../charts/BarList";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatNumber } from "../../routes/panel/lib/format";
import { Module } from "../../routes/panel/Module";
import type { Range } from "./api";
import { useDefinitions, useReservationStats, useReservationUsage, useWeeklyUsage } from "./hooks";
import { formatValue, formatWhen, percent, stateKey } from "./model";
import { Empty, LoadError, RowsSkeleton, TD, TH } from "./parts";

const SEMANA = new Intl.DateTimeFormat("es-PE", { day: "numeric", month: "short", timeZone: "UTC" });
const semana = (d: string) => SEMANA.format(Date.parse(`${d.slice(0, 10)}T12:00:00Z`));
const cifra = (v: number | null, d = 1) => (v === null ? t("stats.noData") : formatNumber(v, d));

export function ReservationsTab({ spaceId, range }: { spaceId: string; range: Range }) {
  const stats = useReservationStats(spaceId, range);
  const defs = useDefinitions();

  if (stats.status === "pending") return <RowsSkeleton rows={6} />;
  if (stats.status === "error") return <LoadError onRetry={() => void stats.refetch()} />;
  const s = stats.data;
  const nombre = (code: string) => defs.data?.find((d) => d.indicator_code === code);
  const ultimos = new Map<string, (typeof s.indicators)[number]>();
  for (const v of [...s.indicators].sort((a, b) => a.day.localeCompare(b.day)))
    if (v.value !== null) ultimos.set(v.indicator_code, v);
  const codigos = [...new Set(s.indicators.map((v) => v.indicator_code))];

  return (
    <div className="flex flex-col gap-(--gap)">
      <div className="grid gap-(--gap) md:grid-cols-3">
        <Module title={t("stats.res.total")}>
          <p className="num text-figure text-fg">{formatNumber(s.total, 0)}</p>
        </Module>
        <Module title={t("stats.res.byState")} className="md:col-span-2">
          {s.total === 0 ? (
            <Empty title={t("stats.res.none")} />
          ) : (
            <BarList
              ariaLabel={t("stats.res.byState")}
              items={Object.entries(s.by_state).map(([k, n]) => ({
                key: k,
                label: t(stateKey(k)),
                value: n,
                display: formatNumber(n, 0),
              }))}
            />
          )}
        </Module>
      </div>
      <div className="grid gap-(--gap) lg:grid-cols-2">
        <Module title={t("stats.res.indicators")}>
          {codigos.length === 0 ? (
            <Empty />
          ) : (
            <dl className="grid grid-cols-[1fr_auto] gap-x-3 gap-y-1.5 text-sm">
              {codigos.map((c) => {
                const d = nombre(c);
                const v = ultimos.get(c);
                return (
                  <div key={c} className="contents">
                    <dt className="text-fg-2">{d?.name ?? t("stats.tab.indicators")}</dt>
                    <dd className={cn("num text-right", v ? "text-fg" : "text-fg-3")}>
                      {(v && formatValue(v.value, d?.unit ?? null)) ?? t("stats.noData")}
                    </dd>
                  </div>
                );
              })}
            </dl>
          )}
        </Module>
        <Module title={t("stats.res.byWeekday")}>
          {s.by_weekday?.length ? (
            <BarList
              ariaLabel={t("stats.res.byWeekday")}
              items={[...s.by_weekday]
                .sort((a, b) => a.weekday - b.weekday)
                .map((w) => ({
                  key: String(w.weekday),
                  label: t(`stats.weekday.${w.weekday}` as Key),
                  value: w.count,
                  display: formatNumber(w.count, 0),
                }))}
            />
          ) : (
            <Empty />
          )}
        </Module>
      </div>
      <Weekly spaceId={spaceId} range={range} />
      <Usage spaceId={spaceId} range={range} />
    </div>
  );
}

function Weekly({ spaceId, range }: { spaceId: string; range: Range }) {
  const q = useWeeklyUsage(spaceId, range, true);
  let cuerpo;
  if (q.status === "pending") cuerpo = <RowsSkeleton rows={4} />;
  else if (q.status === "error") cuerpo = <LoadError onRetry={() => void q.refetch()} />;
  else if (q.data.length === 0) cuerpo = <Empty title={t("stats.res.none")} />;
  else
    cuerpo = (
      <div
        className="-mx-2 overflow-x-auto rounded-inner focus-visible:outline-2 focus-visible:outline-accent"
        tabIndex={0}
        role="region"
        aria-label={t("stats.res.weekly")}
      >
        <table className="w-full min-w-[36rem] text-sm">
          <caption className="sr-only">{t("stats.res.weekly")}</caption>
          <thead>
            <tr className="border-b border-border">
              {(["colWeek", "colReserved", "colUsed", "colNoShow", "colOcc"] as const).map((c, i) => (
                <th key={c} scope="col" className={cn(TH, i > 0 && "text-right")}>
                  {t(`stats.res.${c}`)}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {q.data.map((w) => (
              <tr key={w.week_start} className="border-b border-border last:border-b-0 hover:bg-hover">
                <th scope="row" className={cn(TD, "text-left font-normal text-fg")}>
                  {semana(w.week_start)}
                </th>
                <td className={cn(TD, "num text-right")}>{cifra(w.reserved_hours)}</td>
                <td className={cn(TD, "num text-right")}>{cifra(w.used_hours)}</td>
                <td className={cn(TD, "num text-right")}>{formatNumber(w.no_show_count, 0)}</td>
                <td className={cn(TD, "num text-right")}>{cifra(w.occupancy_during_reservation_p50)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    );
  return <Module title={t("stats.res.weekly")}>{cuerpo}</Module>;
}

function Usage({ spaceId, range }: { spaceId: string; range: Range }) {
  const q = useReservationUsage(spaceId, range, true);
  const filas = q.data?.pages.flatMap((p) => p.items) ?? [];
  let cuerpo;
  if (q.status === "pending") cuerpo = <RowsSkeleton rows={5} />;
  else if (q.status === "error") cuerpo = <LoadError onRetry={() => void q.refetch()} />;
  else if (filas.length === 0) cuerpo = <Empty title={t("stats.res.none")} />;
  else
    cuerpo = (
      <>
        <div
          className="-mx-2 overflow-x-auto rounded-inner focus-visible:outline-2 focus-visible:outline-accent"
          tabIndex={0}
          role="region"
          aria-label={t("stats.res.list")}
        >
          <table className="w-full min-w-[40rem] text-sm">
            <caption className="sr-only">{t("stats.res.list")}</caption>
            <thead>
              <tr className="border-b border-border">
                {(["colWhen", "colState", "colDeclared", "colMeasured", "colCoverage"] as const).map((c, i) => (
                  <th key={c} scope="col" className={cn(TH, i > 1 && "text-right")}>
                    {t(`stats.res.${c}`)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {filas.map((r) => (
                <tr key={r.reservation_id} className="border-b border-border last:border-b-0 hover:bg-hover">
                  <th scope="row" className={cn(TD, "num text-left font-normal text-fg whitespace-nowrap")}>
                    {formatWhen(r.starts_at)}
                  </th>
                  <td className={TD}>{t(stateKey(r.state))}</td>
                  <td className={cn(TD, "num text-right")}>{cifra(r.declared_people, 0)}</td>
                  <td className={cn(TD, "num text-right")}>
                    {t("stats.pair", { a: cifra(r.measured_people_p50), b: cifra(r.measured_people_max, 0) })}
                  </td>
                  <td className={cn(TD, "num text-right")}>{percent(r.coverage, 0)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        {q.hasNextPage ? (
          <Button
            variant="outline"
            className="self-start"
            disabled={q.isFetchingNextPage}
            onClick={() => void q.fetchNextPage()}
          >
            {q.isFetchingNextPage ? t("state.loading") : t("stats.res.more")}
          </Button>
        ) : null}
      </>
    );
  return <Module title={t("stats.res.list")}>{cuerpo}</Module>;
}
