// Piezas comunes de las reservas: etiqueta de estado, avisos, confirmación en línea y celdas de fecha y hora.
import { CircleCheck, TriangleAlert } from "lucide-react";
import { useEffect, useRef, type ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key, type Params } from "../../i18n";
import { cn } from "../../lib/cn";
import type { ReservationStatus } from "./api";
import type { Message, Tone } from "./model";

export const FIELD =
  "h-(--control-h) min-w-0 rounded-control border border-border-strong bg-surface px-2 text-base text-fg aria-invalid:border-critical";

export const TONE_TAG: Record<Tone, string> = {
  ok: "bg-ok-bg text-ok-fg",
  warn: "bg-warn-bg text-warn-fg",
  critical: "bg-critical-bg text-critical-fg",
  nodata: "bg-nodata-bg text-nodata-fg",
  accent: "bg-accent-soft text-fg",
};
export const TONE_DOT: Record<Tone, string> = {
  ok: "bg-ok",
  warn: "bg-warn",
  critical: "bg-critical",
  nodata: "bg-nodata",
  accent: "bg-accent",
};

/** Etiqueta con punto: el color nunca va solo, siempre con su palabra (WCAG 1.4.1). */
export function Tag({ tone, children, className }: { tone: Tone; children: ReactNode; className?: string }) {
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1 rounded-chip px-1.5 py-0.5 text-xs font-medium whitespace-nowrap",
        TONE_TAG[tone],
        className,
      )}
    >
      <span aria-hidden="true" className={cn("size-1.5 shrink-0 rounded-full", TONE_DOT[tone])} />
      {children}
    </span>
  );
}

const STATUS: Record<ReservationStatus, { key: Key; tone: Tone }> = {
  confirmed: { key: "bookings.status.confirmed", tone: "ok" },
  cancelled: { key: "bookings.status.cancelled", tone: "nodata" },
  no_show: { key: "bookings.status.noShow", tone: "warn" },
  released: { key: "bookings.status.released", tone: "warn" },
  completed: { key: "bookings.status.completed", tone: "nodata" },
};

export function StatusTag({
  status,
  ongoing,
  releaseReason,
}: {
  status: ReservationStatus;
  ongoing?: boolean;
  releaseReason?: "no_show" | null;
}) {
  // La liberación por ausencia se dice sin culpa y sin consecuencias (FE-06, RS-08).
  if (status === "released" && releaseReason === "no_show")
    return <Tag tone="nodata">{t("bookings.status.releasedAbsent")}</Tag>;
  if (ongoing && status === "confirmed") return <Tag tone="accent">{t("bookings.status.ongoing")}</Tag>;
  const s = STATUS[status];
  return <Tag tone={s.tone}>{t(s.key)}</Tag>;
}

/** Aviso de error (rol alert) o de éxito (rol status) con un texto del catálogo. */
export function Notice({ kind, message, action }: { kind: "error" | "ok"; message: Message; action?: ReactNode }) {
  const Icono = kind === "error" ? TriangleAlert : CircleCheck;
  return (
    <div
      role={kind === "error" ? "alert" : "status"}
      className={cn(
        "flex items-start gap-2 rounded-control p-2 text-sm datum-flash",
        kind === "error" ? "bg-critical-bg text-critical-fg" : "bg-ok-bg text-ok-fg",
      )}
    >
      <Icono size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
      <p className="min-w-0 flex-1">{t(message.key, message.params)}</p>
      {action}
    </div>
  );
}

/** Confirmación en línea para acciones que no se deshacen; el foco entra en «mantener» y vuelve al disparador al cerrar. */
export function ConfirmInline({
  id,
  title,
  body,
  confirm,
  keep,
  busy,
  onConfirm,
  onKeep,
}: {
  id: string;
  title: string;
  body: string;
  confirm: string;
  keep: string;
  busy: boolean;
  onConfirm: () => void;
  onKeep: () => void;
}) {
  const mantener = useRef<HTMLButtonElement>(null);
  useEffect(() => mantener.current?.focus(), []);
  return (
    <div
      role="alertdialog"
      aria-labelledby={`${id}-t`}
      aria-describedby={`${id}-d`}
      onKeyDown={(e) => {
        if (e.key === "Escape") onKeep();
      }}
      className="flex flex-col gap-2 rounded-control bg-warn-bg p-2"
    >
      <p id={`${id}-t`} className="text-sm font-medium text-warn-fg">
        {title}
      </p>
      <p id={`${id}-d`} className="text-sm text-fg-2">
        {body}
      </p>
      <div className="flex flex-wrap gap-2">
        <Button disabled={busy} onClick={onConfirm}>
          {confirm}
        </Button>
        <Button ref={mantener} variant="ghost" onClick={onKeep}>
          {keep}
        </Button>
      </div>
    </div>
  );
}

/** Rótulo y control apilados, con mensaje de error asociado por `aria-describedby`. */
export function Field({
  id,
  label,
  hint,
  error,
  children,
  className,
}: {
  id: string;
  label: string;
  hint?: string;
  error?: { key: Key; params?: Params } | null;
  children: ReactNode;
  className?: string;
}) {
  return (
    <div className={cn("flex min-w-0 flex-col gap-1", className)}>
      <label htmlFor={id} className="text-sm font-medium text-fg">
        {label}
      </label>
      {children}
      {hint ? (
        <p id={`${id}-h`} className="text-xs text-fg-3">
          {hint}
        </p>
      ) : null}
      {error ? (
        <p id={`${id}-e`} className="text-xs text-critical-fg">
          {t(error.key, error.params)}
        </p>
      ) : null}
    </div>
  );
}

export const describedBy = (id: string, hint: boolean, error: boolean) =>
  [hint ? `${id}-h` : "", error ? `${id}-e` : ""].filter(Boolean).join(" ") || undefined;
