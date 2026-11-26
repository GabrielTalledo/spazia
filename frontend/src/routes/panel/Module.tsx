// Módulo del panel: recuadro de 1 px con título y acción opcional; base común de todos los módulos (y de la consola de dispositivos).
import type { ReactNode } from "react";
import { cn } from "../../lib/cn";

interface Props {
  title: string;
  actions?: ReactNode;
  className?: string;
  children: ReactNode;
}

export function Module({ title, actions, className, children }: Props) {
  return (
    <section
      aria-label={title}
      className={cn(
        "flex min-w-0 flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card)",
        className,
      )}
    >
      <header className="flex min-h-(--control-h) flex-wrap items-center justify-between gap-x-2">
        <h2 className="min-w-0 text-base font-semibold text-fg">{title}</h2>
        {actions}
      </header>
      {children}
    </section>
  );
}

/** Mensaje breve dentro de un módulo sin datos o con error. */
export function ModuleNote({ title, hint, action }: { title: string; hint?: string; action?: ReactNode }) {
  return (
    <div className="flex flex-1 flex-col items-start justify-center gap-1 py-2">
      <p className="text-base font-medium text-fg">{title}</p>
      {hint ? <p className="text-sm text-fg-2">{hint}</p> : null}
      {action}
    </div>
  );
}
