// Piezas comunes de las vistas de auditoría y registros: campo de formulario, fecha legible y lista con estados.
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";

export const CAMPO =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg placeholder:text-placeholder hover:border-fg-3 aria-invalid:border-critical";

const FECHA = new Intl.DateTimeFormat("es-PE", { dateStyle: "short", timeStyle: "medium" });
export const formatWhen = (iso: string) => FECHA.format(new Date(iso));

interface CampoProps {
  id: string;
  label: string;
  error?: string;
  hint?: string;
  children: ReactNode;
}

export function Campo({ id, label, error, hint, children }: CampoProps) {
  return (
    <div className="grid min-w-0 content-start gap-1">
      <label htmlFor={id} className="text-xs font-medium text-fg-2">
        {label}
      </label>
      {children}
      {hint && !error ? (
        <p id={`${id}-hint`} className="text-xs text-fg-3">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={`${id}-err`} role="alert" className="text-xs text-critical-fg">
          {error}
        </p>
      ) : null}
    </div>
  );
}

interface EstadosProps {
  status: "pending" | "error" | "success";
  vacio: boolean;
  icon: LucideIcon;
  errorTitle: string;
  emptyTitle: string;
  emptyHint: string;
  onRetry: () => void;
  children: ReactNode;
}

/** Carga, error y vacío diseñados (SPEC-004 §2.8); con datos, dibuja la lista. */
export function Estados({ status, vacio, icon, errorTitle, emptyTitle, emptyHint, onRetry, children }: EstadosProps) {
  if (status === "pending") return <Skeleton className="h-64" />;
  if (status === "error")
    return (
      <EmptyState
        icon={icon}
        title={errorTitle}
        hint={t("state.errorHint")}
        action={<Button onClick={onRetry}>{t("state.retry")}</Button>}
      />
    );
  if (vacio) return <EmptyState icon={icon} title={emptyTitle} hint={emptyHint} />;
  return <>{children}</>;
}
