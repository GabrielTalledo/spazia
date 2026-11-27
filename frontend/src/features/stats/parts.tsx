// Piezas comunes de la vista de estadísticas, con el mismo lenguaje visual del panel y las reservas: selector segmentado
// (grupo con `aria-pressed`, como HistoryModule), estados de carga, error y vacío diseñados, aviso y clases de campo.
import { TriangleAlert, Info, CircleCheck } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { ModuleNote } from "../../routes/panel/Module";

export const FIELD =
  "h-(--control-h) min-w-0 rounded-control border border-border-strong bg-surface px-2 text-base text-fg aria-invalid:border-critical";

export function Segmented<T extends string>({
  label,
  options,
  value,
  onChange,
}: {
  label: string;
  options: { value: T; label: string }[];
  value: T;
  onChange: (v: T) => void;
}) {
  return (
    <div role="group" aria-label={label} className="flex flex-wrap gap-1">
      {options.map((o) => (
        <button
          key={o.value}
          type="button"
          aria-pressed={o.value === value}
          onClick={() => onChange(o.value)}
          className={cn(
            "motion-fade h-(--control-h) rounded-control border px-2 text-sm transition-[background-color,border-color,transform] duration-(--dur-fast) ease-spazia motion-safe:active:scale-[0.97]",
            o.value === value
              ? "border-accent bg-accent-soft font-medium text-fg"
              : "border-border-strong bg-surface text-fg-2 hover:bg-hover hover:text-fg",
          )}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}

/** Esqueleto de filas con la altura del contenido final (sin salto de diseño). */
export function RowsSkeleton({ rows = 6, className }: { rows?: number; className?: string }) {
  return (
    <div role="status" className={cn("flex flex-col gap-1.5", className)}>
      {Array.from({ length: rows }, (_, i) => (
        <Skeleton key={i} className="h-9" />
      ))}
      <span className="sr-only">{t("state.loading")}</span>
    </div>
  );
}

export function LoadError({ onRetry }: { onRetry: () => void }) {
  return (
    <ModuleNote
      title={t("stats.loadError")}
      hint={t("stats.loadErrorHint")}
      action={
        <Button variant="outline" onClick={onRetry}>
          {t("state.retry")}
        </Button>
      }
    />
  );
}

export function Empty({ title, hint }: { title?: string; hint?: string }) {
  return <ModuleNote title={title ?? t("stats.empty.title")} hint={hint ?? t("stats.empty.hint")} />;
}

const AVISO = {
  warn: { icon: TriangleAlert, cls: "bg-warn-bg text-warn-fg", role: "status" },
  info: { icon: Info, cls: "bg-sunken text-fg-2", role: undefined },
  ok: { icon: CircleCheck, cls: "bg-ok-bg text-ok-fg", role: "status" },
  error: { icon: TriangleAlert, cls: "bg-critical-bg text-critical-fg", role: "alert" },
} as const;

export function Callout({ kind, children }: { kind: keyof typeof AVISO; children: ReactNode }) {
  const a = AVISO[kind];
  const Icono = a.icon;
  return (
    <div role={a.role} className={cn("datum-flash flex items-start gap-2 rounded-control p-2 text-sm", a.cls)}>
      <Icono size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
      <div className="min-w-0 flex-1">{children}</div>
    </div>
  );
}

/** Encabezado de columna de tabla densa. */
export const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2";
export const TD = "px-2 py-1.5 align-middle";
