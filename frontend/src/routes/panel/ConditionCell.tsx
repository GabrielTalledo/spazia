// Celda de condición (FE-39, SPEC-008 R3, R4): valor, unidad, edad, categoría y mini gráfico; sin dato = borde discontinuo y edad, nunca 0.
import type { SeriesPoint, SpaceVariable, VariableState } from "../../api/endpoints";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useNewDatumFlash } from "./hooks/useNewDatumFlash";
import { freshness } from "./lib/frescura";
import { formatAge, formatNumber, isOrientative, variableName } from "./lib/format";
import { Sparkline } from "./Sparkline";

interface Props {
  variable: SpaceVariable;
  estado: VariableState | undefined;
  /** Instante en que llegó el estado y reloj actual: la edad sigue corriendo entre lecturas. */
  fetchedAt: number;
  now: number;
  points: SeriesPoint[] | undefined;
  selected: boolean;
  onSelect: () => void;
}

export function ConditionCell({ variable, estado, fetchedAt, now, points, selected, onSelect }: Props) {
  const f = freshness(estado, now, fetchedAt);
  const flash = useNewDatumFlash(estado?.age_s ?? null, fetchedAt);
  const nombre = variableName(variable.code);
  const categoria = estado?.category ? variable.categories?.find((c) => c.code === estado.category) : undefined;
  const valor = f.value;
  const sinDato = valor === null;
  return (
    <button
      type="button"
      aria-pressed={selected}
      title={t("panel.selectVariable", { name: nombre })}
      onClick={onSelect}
      className={cn(
        "motion-fade flex h-11 min-w-0 items-center gap-2 rounded-card border px-(--pad-card) text-left sm:h-(--tile-h) sm:flex-col sm:items-stretch sm:justify-between sm:gap-1 sm:py-2",
        sinDato ? "border-dashed border-nodata bg-nodata-bg" : "border-border bg-surface hover:bg-hover",
        selected && "border-solid border-accent ring-1 ring-accent",
      )}
    >
      <span className="flex min-w-0 flex-1 items-center justify-between gap-2 sm:flex-none">
        <span className="truncate text-sm text-fg-2">{nombre}</span>
        <Sparkline points={sinDato ? [] : (points ?? [])} />
      </span>
      <span className="flex min-w-0 flex-col sm:gap-0.5">
        {valor === null ? (
          <span className="text-figure font-semibold text-nodata-fg">{t("panel.noData")}</span>
        ) : (
          <span key={flash} className="datum-flash num flex items-baseline gap-1">
            <span className="text-figure leading-tight font-semibold text-fg">
              {formatNumber(valor, variable.precision ?? 1)}
            </span>
            <span className="text-sm text-fg-2">{variable.unit}</span>
          </span>
        )}
        <span className="truncate text-xs text-fg-2">
          {f.ageS === null
            ? t("panel.noReadings")
            : sinDato
              ? t("panel.lastData", { age: formatAge(f.ageS) })
              : formatAge(f.ageS)}
          {!sinDato && categoria ? (
            <>
              <span
                aria-hidden="true"
                className="mr-1 ml-2 inline-block size-2 rounded-chip border border-(--cat-edge) align-middle"
                style={{ background: categoria.color }}
              />
              {categoria.label}
            </>
          ) : null}
          {!sinDato && isOrientative(variable.code) ? ` · ${t("panel.orientativeValue")}` : ""}
        </span>
      </span>
    </button>
  );
}
