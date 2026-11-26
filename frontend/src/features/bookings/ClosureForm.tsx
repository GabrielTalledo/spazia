// Formulario para programar un cierre o mantenimiento (FE-09, FE-22): motivo, rango en la hora del espacio,
// descripción para las personas y aviso a quienes tengan reserva. Base: bloque de cierres de ReservasConfig del MVP.
import { Wrench } from "lucide-react";
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import { BookingError, type ClosureReason } from "./api";
import { useCreateClosure } from "./hooks";
import { describeError, validateClosure, zonedInstant, type ClosureDraft, type Message, type Tone } from "./model";
import { describedBy, Field, FIELD, Notice } from "./parts";

export const REASONS: { id: ClosureReason; key: Key; tone: Tone }[] = [
  { id: "maintenance", key: "bookings.reason.maintenance", tone: "warn" },
  { id: "environmental", key: "bookings.reason.environmental", tone: "critical" },
  { id: "administrative", key: "bookings.reason.administrative", tone: "nodata" },
];
export const reasonOf = (r: ClosureReason) => REASONS.find((x) => x.id === r) ?? REASONS[0];

interface Props {
  spaceId: string;
  tz: string;
  now: number;
  today: string;
}

const vacio = (today: string): ClosureDraft & { reason: ClosureReason; notify: boolean } => ({
  reason: "maintenance",
  date: today,
  from: "",
  toDate: today,
  to: "",
  description: "",
  notify: true,
});

export function ClosureForm({ spaceId, tz, now, today }: Props) {
  const crear = useCreateClosure(spaceId);
  const [f, setF] = useState(() => vacio(today));
  const [intento, setIntento] = useState(false);
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const errores = validateClosure(f, tz, now);
  const ver = (k: "range" | "description") => (intento && errores[k] ? { key: errores[k]! } : null);
  const poner = (cambio: Partial<typeof f>) => {
    setF((x) => ({ ...x, ...cambio }));
    setAviso(null);
  };

  const enviar = (e: FormEvent) => {
    e.preventDefault();
    setIntento(true);
    if (errores.range || errores.description) return;
    crear.mutate(
      {
        starts_at: zonedInstant(f.date, f.from, tz),
        ends_at: zonedInstant(f.toDate, f.to, tz),
        reason: f.reason,
        description: f.description.trim(),
        notify_affected: f.notify,
      },
      {
        onSuccess: (c) => {
          const n = c?.affected_reservations ?? 0;
          setAviso({
            kind: "ok",
            message:
              n === 0
                ? { key: "bookings.closures.done" }
                : n === 1
                  ? { key: "bookings.closures.doneAffected.one" }
                  : { key: "bookings.closures.doneAffected.other", params: { n } },
          });
          setF(vacio(today));
          setIntento(false);
        },
        onError: (err) =>
          setAviso({
            kind: "error",
            message:
              err instanceof BookingError && err.status === 409
                ? { key: "bookings.closures.conflict" }
                : describeError(err),
          }),
      },
    );
  };

  const errRango = ver("range");
  const errDesc = ver("description");
  return (
    <Module title={t("bookings.closures.formTitle")} className="self-start">
      <form noValidate onSubmit={enviar} className="flex flex-col gap-3">
        <Field id="cl-reason" label={t("bookings.closures.reason")}>
          <select
            id="cl-reason"
            value={f.reason}
            onChange={(e) => poner({ reason: e.target.value as ClosureReason })}
            className={FIELD}
          >
            {REASONS.map((r) => (
              <option key={r.id} value={r.id}>
                {t(r.key)}
              </option>
            ))}
          </select>
        </Field>
        <fieldset className="flex flex-col gap-2" aria-describedby={errRango ? "cl-range-e" : "cl-range-h"}>
          <div className="grid grid-cols-2 gap-2">
            <Field id="cl-from-date" label={t("bookings.closures.fromDate")}>
              <input
                id="cl-from-date"
                type="date"
                min={today}
                value={f.date}
                aria-invalid={Boolean(errRango) || undefined}
                onChange={(e) =>
                  poner({ date: e.target.value, toDate: f.toDate < e.target.value ? e.target.value : f.toDate })
                }
                className={cn(FIELD, "num")}
              />
            </Field>
            <Field id="cl-from-time" label={t("bookings.closures.fromTime")}>
              <input
                id="cl-from-time"
                type="time"
                step={300}
                value={f.from}
                aria-invalid={Boolean(errRango) || undefined}
                onChange={(e) => poner({ from: e.target.value })}
                className={cn(FIELD, "num")}
              />
            </Field>
            <Field id="cl-to-date" label={t("bookings.closures.toDate")}>
              <input
                id="cl-to-date"
                type="date"
                min={f.date || today}
                value={f.toDate}
                aria-invalid={Boolean(errRango) || undefined}
                onChange={(e) => poner({ toDate: e.target.value })}
                className={cn(FIELD, "num")}
              />
            </Field>
            <Field id="cl-to-time" label={t("bookings.closures.toTime")}>
              <input
                id="cl-to-time"
                type="time"
                step={300}
                value={f.to}
                aria-invalid={Boolean(errRango) || undefined}
                onChange={(e) => poner({ to: e.target.value })}
                className={cn(FIELD, "num")}
              />
            </Field>
          </div>
          <p id="cl-range-h" className="text-xs text-fg-3">
            {t("bookings.closures.inSpaceTime")}
          </p>
          {errRango ? (
            <p id="cl-range-e" className="text-xs text-critical-fg">
              {t(errRango.key)}
            </p>
          ) : null}
        </fieldset>
        <Field
          id="cl-desc"
          label={t("bookings.closures.description")}
          hint={t("bookings.closures.descriptionHint")}
          error={errDesc}
        >
          <textarea
            id="cl-desc"
            rows={3}
            maxLength={500}
            value={f.description}
            aria-invalid={Boolean(errDesc) || undefined}
            aria-describedby={describedBy("cl-desc", true, Boolean(errDesc))}
            onChange={(e) => poner({ description: e.target.value })}
            className={cn(FIELD, "h-auto py-1.5")}
          />
        </Field>
        <div className="flex items-start gap-2">
          <input
            id="cl-notify"
            type="checkbox"
            checked={f.notify}
            aria-describedby="cl-notify-h"
            onChange={(e) => poner({ notify: e.target.checked })}
            className="mt-1 size-4 shrink-0 accent-(--color-accent)"
          />
          <div className="flex flex-col gap-0.5">
            <label htmlFor="cl-notify" className="text-sm text-fg">
              {t("bookings.closures.notify")}
            </label>
            <p id="cl-notify-h" className="text-xs text-fg-3">
              {t("bookings.closures.notifyHint")}
            </p>
          </div>
        </div>
        {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
        <div>
          <Button type="submit" disabled={crear.isPending}>
            <Wrench size={14} aria-hidden="true" />
            {crear.isPending ? t("bookings.closures.submitting") : t("bookings.closures.submit")}
          </Button>
        </div>
      </form>
    </Module>
  );
}
