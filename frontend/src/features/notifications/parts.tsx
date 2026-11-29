// Piezas comunes de las notificaciones: interruptor accesible, icono por tipo de aviso, tarjeta de módulo y aviso breve.
// El interruptor sigue la estructura de `@shadcn/switch` sobre un botón nativo (sin dependencia nueva) y solo anima transform.
import {
  AlarmClock,
  BellRing,
  CalendarClock,
  CalendarCheck,
  CalendarMinus,
  CalendarRange,
  CalendarX2,
  ClipboardList,
  FileText,
  Hourglass,
  Info,
  Mail,
  Megaphone,
  MessageSquareText,
  Newspaper,
  Send,
  Siren,
  Ticket,
  TriangleAlert,
  Wrench,
  type LucideIcon,
} from "lucide-react";
import { useId, type ReactNode } from "react";
import { cn } from "../../lib/cn";
import type { SourceKind } from "./api";

export const KIND_ICON: Record<SourceKind, LucideIcon> = {
  alert: TriangleAlert,
  notice: Megaphone,
  reservation: CalendarCheck,
  system: Info,
  closure: CalendarX2,
  report: FileText,
  bulletin: Newspaper,
  daily_ops: ClipboardList,
  reminder: AlarmClock,
  reservation_event: CalendarClock,
  waitlist_offer: Hourglass,
  reservation_released: CalendarMinus,
  series_conflict: CalendarRange,
  event_registration: Ticket,
  newsletter: Mail,
  send_approval: Send,
  survey: MessageSquareText,
  incident: Siren,
  work_item: Wrench,
};
export const FallbackIcon = BellRing;

export function Switch({
  checked,
  onChange,
  label,
  disabled,
  describedBy,
}: {
  checked: boolean;
  onChange: (v: boolean) => void;
  label: string;
  disabled?: boolean;
  describedBy?: string;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      aria-describedby={describedBy}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={cn(
        "relative inline-flex h-6 w-10 shrink-0 items-center rounded-full border transition-colors duration-(--dur-fast) ease-spazia disabled:cursor-not-allowed disabled:opacity-50 motion-reduce:transition-none",
        checked ? "border-accent bg-accent" : "border-border-strong bg-sunken hover:bg-hover",
      )}
    >
      <span
        aria-hidden="true"
        className={cn(
          "ml-0.5 size-4 rounded-full bg-surface shadow-card transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none",
          checked ? "translate-x-4" : "translate-x-0",
        )}
      />
    </button>
  );
}

/** Módulo del panel con título, ayuda y acción opcional; misma forma que el resto de las vistas. */
export function Module({
  title,
  hint,
  icon: Icono,
  action,
  children,
  className,
}: {
  title: string;
  hint?: string;
  icon: LucideIcon;
  action?: ReactNode;
  children?: ReactNode;
  className?: string;
}) {
  const id = useId();
  return (
    <section
      aria-labelledby={id}
      className={cn(
        "flex min-w-0 flex-col gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card",
        className,
      )}
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <Icono size={14} aria-hidden="true" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 id={id} className="text-base font-semibold text-fg">
            {title}
          </h2>
          {hint ? <p className="text-xs text-fg-3">{hint}</p> : null}
        </div>
        {action}
      </div>
      {children}
    </section>
  );
}

/** Resultado breve de una acción (rol status), con la misma entrada sutil que el resto de la interfaz. */
export function Toast({ text, error, collapse }: { text: string | null; error?: boolean; collapse?: boolean }) {
  return (
    <p
      role={error ? "alert" : "status"}
      // Plegado, sin texto no ocupa sitio ni separación, pero sigue en el árbol accesible para anunciar el resultado.
      className={cn(
        collapse && !text ? "sr-only" : "min-h-4 text-xs",
        error ? "text-critical-fg" : "text-ok-fg",
        text && "datum-flash",
      )}
    >
      {text ?? ""}
    </p>
  );
}
