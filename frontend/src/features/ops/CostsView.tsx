// Vista «Costos y observabilidad» (/admin/costs, FE-93, FE-92, RNF-11): gasto del mes por servicio con su presupuesto y
// proyección, junto a la salud del servicio (objetivos y alarmas). Base: MetricCard y BasisTag de la vista de estado del MVP, recreadas con los tokens (sin importar archivos).
import { RefreshCw, TriangleAlert, Wallet } from "lucide-react";
import { useSearchParams } from "react-router";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import type { CostSummary } from "./api";
import {
  BUDGET_VERDICT,
  budgetTone,
  asOf,
  budgetUse,
  byAmount,
  closing,
  currentMonth,
  money,
  MONTH_FORMAT,
  serviceKey,
} from "./costsModel";
import { costsMessages } from "./costsMessages";
import { MonthPicker } from "./MonthPicker";
import { useCosts, useHealth } from "./hooks";
import { opsMessages } from "./messages";
import { num } from "./model";
import { ServiceSection } from "./ServiceSection";

registerMessages(opsMessages);
registerMessages(costsMessages);

function Tile({ label, value, hint }: { label: string; value: string | null; hint?: string }) {
  return (
    <li className="flex min-w-0 flex-col gap-1 rounded-card border border-border bg-surface p-(--pad-card)">
      <span className="truncate text-xs text-fg-2">{label}</span>
      <span className="num text-title font-semibold text-fg">
        {value ?? <span className="text-fg-3">{t("costs.tile.none")}</span>}
      </span>
      {hint ? <span className="truncate text-xs text-fg-3">{hint}</span> : null}
    </li>
  );
}

/** Barra del presupuesto: la marca vertical es el tope; pasar de ella es superarlo (misma forma que la de los ensayos). */
function BudgetBar({ uso }: { uso: number | null }) {
  const tono = budgetTone(uso);
  const fuera = uso !== null && uso >= 1;
  return (
    <div className="grid gap-1">
      <div className="flex items-center justify-between gap-2 text-xs">
        <span className="text-fg-2">{t("costs.budget.label")}</span>
        <span className="flex items-center gap-2">
          {uso !== null ? (
            <span className="num text-fg">{t("costs.budget.used", { pct: num(uso * 100, 0) })}</span>
          ) : null}
          <Badge tone={tono}>{t(BUDGET_VERDICT[tono])}</Badge>
        </span>
      </div>
      <div aria-hidden="true" className="relative h-1.5 overflow-hidden rounded-full bg-sunken">
        <div
          className={cn(
            "h-full w-full origin-left rounded-full transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none",
            fuera ? "bg-critical" : tono === "warn" ? "bg-warn" : "bg-ok",
          )}
          style={{ transform: `scaleX(${Math.min(uso ?? 0, 1.5) / 1.5})` }}
        />
        <span className="absolute inset-y-0 w-px bg-fg-2" style={{ left: `${(1 / 1.5) * 100}%` }} />
      </div>
    </div>
  );
}

function Spend({ data }: { data: CostSummary }) {
  const cierre = closing(data);
  const fecha = asOf(data.as_of);
  const cerrado = data.month !== currentMonth();
  const items = byAmount(data.items);
  const mayor = Math.max(0, ...items.map((i) => i.amount_usd ?? 0));
  return (
    <div className="grid min-w-0 content-start gap-(--gap)">
      <Module title={t("costs.spend.title")} hint={t("costs.spend.hint")} icon={Wallet}>
        <ul aria-label={t("costs.tiles.label")} className="grid grid-cols-1 gap-(--gap) sm:grid-cols-2 lg:grid-cols-4">
          <Tile label={t("costs.tile.total")} value={money(data.total_usd)} />
          <Tile label={t("costs.tile.budget")} value={money(data.budget_usd)} />
          <Tile
            label={t("costs.tile.projection")}
            value={money(cierre)}
            hint={t(cerrado ? "costs.tile.closedHint" : "costs.tile.projectionHint")}
          />
          {data.ai_usd !== null && data.ai_usd !== undefined ? (
            <Tile
              label={t("costs.tile.ai")}
              value={money(data.ai_usd)}
              hint={t("costs.tile.aiHint", { reserved: money(data.ai_reserved_usd ?? 0) ?? "" })}
            />
          ) : null}
        </ul>
        <p className="text-xs text-fg-3">{fecha ? t("costs.tile.asOf", { date: fecha }) : t("costs.tile.noAsOf")}</p>
        <BudgetBar uso={budgetUse(cierre, data.budget_usd)} />
      </Module>
      <Module title={t("costs.services.title")} hint={t("costs.services.hint")} icon={Wallet}>
        {items.length === 0 ? (
          <p className="text-sm text-fg-2">{t("costs.services.none")}</p>
        ) : (
          <ul aria-label={t("costs.services.list")} className="divide-y divide-border">
            {items.map((i) => (
              <li key={i.service} className="grid gap-1 py-1.5">
                <div className="flex items-center gap-2">
                  <span className="min-w-0 flex-1 truncate text-sm font-medium text-fg">
                    {t(serviceKey(i.service))}
                  </span>
                  {i.projected_usd !== null && i.projected_usd !== undefined ? (
                    <span className="num hidden text-xs text-fg-3 sm:inline">
                      {t("costs.service.projected", { amount: money(i.projected_usd) ?? "" })}
                    </span>
                  ) : null}
                  <Badge tone={i.basis === "measured" ? "ok" : "outline"}>{t(`costs.basis.${i.basis}`)}</Badge>
                  <span className="num w-20 shrink-0 text-right text-sm text-fg">
                    {money(i.amount_usd) ?? t("costs.tile.none")}
                  </span>
                </div>
                <div aria-hidden="true" className="h-1 overflow-hidden rounded-full bg-sunken">
                  <div
                    className="h-full w-full origin-left rounded-full bg-accent transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none"
                    style={{ transform: `scaleX(${mayor > 0 ? (i.amount_usd ?? 0) / mayor : 0})` }}
                  />
                </div>
              </li>
            ))}
          </ul>
        )}
      </Module>
    </div>
  );
}

/** Esqueleto con la rejilla final: ninguna sección ya pintada se mueve cuando llega la otra lectura (RNF-17). */
function CostsSkeleton() {
  return (
    <div
      role="status"
      aria-label={t("state.loading")}
      className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]"
    >
      <div className="grid content-start gap-(--gap)">
        <Skeleton className="h-52" />
        <Skeleton className="h-64" />
      </div>
      <div className="grid content-start gap-(--gap)">
        <div className="grid grid-cols-2 gap-(--gap) lg:grid-cols-3">
          {Array.from({ length: 6 }, (_, i) => (
            <Skeleton key={i} className="h-24" />
          ))}
        </div>
        <Skeleton className="h-56" />
      </div>
    </div>
  );
}

export default function CostsView() {
  const [params, setParams] = useSearchParams();
  const pedido = params.get("mes");
  const mes = pedido && MONTH_FORMAT.test(pedido) ? pedido : undefined;
  const costos = useCosts(mes);
  const salud = useHealth();
  const cargando = costos.status === "pending" || salud.status === "pending";
  const actualizando = costos.isFetching || salud.isFetching;
  const refrescar = () => void Promise.all([costos.refetch(), salud.refetch()]);
  const elegir = (valor: string) =>
    setParams((p) => {
      const n = new URLSearchParams(p);
      if (MONTH_FORMAT.test(valor) && valor !== currentMonth()) n.set("mes", valor);
      else n.delete("mes");
      return n;
    });

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-x-2 gap-y-1">
        <div className="min-w-0 basis-full sm:basis-0 sm:flex-1">
          <h1 className="text-title font-semibold text-fg">{t("costs.title")}</h1>
          <p className="text-sm text-fg-2">{t("costs.hint")}</p>
        </div>
        <MonthPicker value={mes ?? currentMonth()} max={currentMonth()} onChange={elegir} />
        <Button variant="outline" onClick={refrescar} disabled={actualizando}>
          <RefreshCw
            size={14}
            aria-hidden="true"
            className={cn(actualizando && "animate-spin motion-reduce:animate-none")}
          />
          {t("costs.refresh")}
        </Button>
      </header>
      {cargando ? (
        <CostsSkeleton />
      ) : (
        <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]">
          {costos.data ? (
            <Spend data={costos.data} />
          ) : (
            <EmptyState
              icon={TriangleAlert}
              title={t("costs.error.title")}
              hint={t("costs.error.hint")}
              action={<Button onClick={refrescar}>{t("costs.retry")}</Button>}
            />
          )}
          <ServiceSection data={salud.data} failed={salud.status === "error"} />
        </div>
      )}
    </section>
  );
}
