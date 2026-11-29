// Tarjeta de indicador importada del MVP (`shared/ui/KpiCard.tsx`): título de una línea, cifra tabular con unidad, variación
// con sentido favorable, edad del dato y minigráfico opcionales; sin valor muestra «Sin dato» y oculta la variación (INV-03).
import { Info, Minus, TrendingDown, TrendingUp, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { Sparkline } from "../../charts/Sparkline";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Card } from "./Card";
import { ReferentialTag } from "./ReferentialTag";
import { Skeleton } from "./Skeleton";
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from "./Tooltip";

export interface KpiDelta {
  value: number | null;
  unit?: string;
  digits?: number;
  /** Contexto de la comparación, del catálogo (por ejemplo, «frente a ayer»). */
  hint?: string;
  /** Sentido favorable: colorea la variación; ausente o nulo es neutro. */
  good?: boolean | null;
}

interface Props {
  title: string;
  icon?: LucideIcon;
  /** Nulo o ausente: «Sin dato», sin variación ni minigráfico. */
  value: ReactNode | null | undefined;
  unit?: string;
  delta?: KpiDelta;
  /** Edad del dato ya formateada por la vista (componente de edad del panel). */
  age?: ReactNode;
  spark?: (number | null)[];
  referential?: boolean;
  /** Insignia de estado junto a la variación. */
  badge?: ReactNode;
  /** Definición del indicador y tamaño de muestra, en la ayuda emergente del icono de información. */
  hint?: ReactNode;
  n?: number;
  footer?: ReactNode;
  loading?: boolean;
  className?: string;
}

const formatDelta = (v: number | null, digits: number) =>
  v === null
    ? "—"
    : new Intl.NumberFormat("es-PE", {
        maximumFractionDigits: digits,
        minimumFractionDigits: digits,
        signDisplay: "exceptZero",
      }).format(v);

function DeltaChip({ delta }: { delta: KpiDelta }) {
  const v = delta.value;
  const dir = v === null || Math.abs(v) < 1e-9 ? 0 : v > 0 ? 1 : -1;
  const Icono = dir > 0 ? TrendingUp : dir < 0 ? TrendingDown : Minus;
  const tono =
    dir === 0 || delta.good === null || delta.good === undefined
      ? "bg-nodata-bg text-nodata-fg"
      : delta.good
        ? "bg-ok-bg text-ok-fg"
        : "bg-warn-bg text-warn-fg";
  return (
    <span className="inline-flex items-center gap-1.5">
      <span className={cn("num inline-flex items-center gap-1 rounded-full px-1.5 py-0.5 text-xs font-medium", tono)}>
        <Icono aria-hidden="true" className="size-3" />
        {formatDelta(v, delta.digits ?? 1)}
        {delta.unit ? ` ${delta.unit}` : ""}
      </span>
      {delta.hint ? <span className="text-xs text-fg-2">{delta.hint}</span> : null}
    </span>
  );
}

function Definition({ title, hint, n }: { title: string; hint?: ReactNode; n?: number }) {
  return (
    <TooltipProvider>
      <Tooltip>
        <TooltipTrigger
          aria-label={t("ui.definitionOf", { title })}
          className="inline-flex size-6 items-center justify-center rounded-control text-fg-3 transition-colors duration-(--dur-fast) hover:bg-hover hover:text-fg"
        >
          <Info aria-hidden="true" className="size-3.5" />
        </TooltipTrigger>
        <TooltipContent>
          {hint}
          {n !== undefined ? <span className="num block">{t("ui.sample", { n })}</span> : null}
        </TooltipContent>
      </Tooltip>
    </TooltipProvider>
  );
}

export function KpiCard({
  title,
  icon: Icono,
  value,
  unit,
  delta,
  age,
  spark,
  referential = false,
  badge,
  hint,
  n,
  footer,
  loading = false,
  className,
}: Props) {
  const sinDato = value === null || value === undefined;
  return (
    <Card variant="kpi" className={cn("h-full", className)}>
      <div className="flex items-start justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2">
          {Icono ? (
            <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-inner bg-accent-soft text-accent">
              <Icono aria-hidden="true" className="size-4" />
            </span>
          ) : null}
          <h3 className="truncate text-sm leading-tight font-semibold text-fg">{title}</h3>
        </div>
        <div className="flex shrink-0 items-center gap-1">
          {referential ? <ReferentialTag /> : null}
          {hint || n !== undefined ? <Definition title={title} hint={hint} n={n} /> : null}
        </div>
      </div>
      {loading ? (
        <div className="mt-3 grid gap-2" aria-busy="true">
          <Skeleton className="h-8 w-24" />
          <Skeleton className="h-4 w-20" />
        </div>
      ) : (
        <div className="mt-3 flex items-end justify-between gap-3">
          <div className="min-w-0">
            <div className="flex min-w-0 flex-wrap items-baseline gap-x-1">
              {sinDato ? (
                <span className="text-base font-semibold text-fg-2">{t("ui.noData")}</span>
              ) : (
                <span className="num font-display text-figure leading-none font-semibold text-fg">{value}</span>
              )}
              {unit && !sinDato ? <span className="text-sm text-fg-2">{unit}</span> : null}
            </div>
            <div className="mt-1.5 flex flex-wrap items-center gap-x-3 gap-y-1">
              {badge && !sinDato ? badge : null}
              {delta && !sinDato ? <DeltaChip delta={delta} /> : null}
              {age}
            </div>
          </div>
          {spark && !sinDato ? (
            <span aria-hidden="true" className="shrink-0 text-accent">
              <Sparkline values={spark} />
            </span>
          ) : null}
        </div>
      )}
      {footer ? <div className="mt-3 border-t border-border pt-2 text-sm">{footer}</div> : null}
    </Card>
  );
}
