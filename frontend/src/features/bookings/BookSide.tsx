// Columna lateral de «Reservar»: resumen de la franja elegida con duración, personas y condición esperada,
// reglas del espacio y próximas reservas de la persona. Base: paso de confirmación del BookingWizard del MVP.
import { CalendarCheck, CalendarX2 } from "lucide-react";
import type { ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import type { BookingPolicy, Reservation, Slot } from "./api";
import { formatDay, LEVEL_TONE, spanParams, splitMine, worstLevel, zoneDate, type Message } from "./model";
import { describedBy, Field, FIELD, Notice, StatusTag, Tag } from "./parts";

export const LEVEL_KEY = {
  low: "bookings.level.low",
  moderate: "bookings.level.moderate",
  high: "bookings.level.high",
  very_high: "bookings.level.veryHigh",
  extreme: "bookings.level.extreme",
} as const satisfies Record<string, Key>;

export const span = (min: number) => {
  const m: Message = spanParams(min);
  return t(m.key, m.params);
};

export function Resumen(p: {
  slots: Slot[];
  inicio: number;
  cantidad: number;
  opciones: number[];
  policy: BookingPolicy;
  personas: number;
  tope: number;
  error: Message | null;
  busy: boolean;
  day: string;
  hora: (iso: string) => string;
  onCantidad: (n: number) => void;
  onPersonas: (n: number) => void;
  onConfirm: () => void;
  onClear: () => void;
  /** «Repetir cada semana» (FE-07): al marcarlo, el formulario de la serie reemplaza la confirmación simple. */
  repeat: boolean;
  onRepeat: (v: boolean) => void;
  series: (minutes: number, partyInvalid: boolean) => ReactNode;
}) {
  const desde = p.slots[p.inicio];
  const hasta = p.slots[p.inicio + Math.max(p.cantidad, 1) - 1];
  const minutos = (n: number) =>
    (Date.parse(p.slots[p.inicio + n - 1].ends_at) - Date.parse(p.slots[p.inicio].starts_at)) / 60_000;
  const nivel = p.cantidad ? worstLevel(p.slots, p.inicio, p.cantidad) : null;
  const sinDatos = p.cantidad > 0 && !nivel;
  const tono = nivel ? LEVEL_TONE[nivel] : "nodata";
  const consejo: Key =
    tono === "ok"
      ? "bookings.condition.advice.low"
      : tono === "warn"
        ? "bookings.condition.advice.moderate"
        : "bookings.condition.advice.high";
  const personasMal = !Number.isInteger(p.personas) || p.personas < 1 || p.personas > p.tope;

  return (
    <div className="flex flex-col gap-3 datum-flash">
      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-1 text-sm">
        <dt className="text-fg-2">{t("bookings.summary.day")}</dt>
        <dd className="text-fg first-letter:uppercase">{formatDay(p.day, "long")}</dd>
        <dt className="text-fg-2">{t("bookings.summary.time")}</dt>
        <dd className="num text-fg">
          {t("bookings.summary.range", { from: p.hora(desde.starts_at), to: p.hora(hasta.ends_at) })}
        </dd>
      </dl>

      {p.opciones.length === 0 ? (
        <p className="rounded-control bg-warn-bg p-2 text-sm text-warn-fg" role="status">
          {t("bookings.summary.minNotReached", { span: span(p.policy.min_minutes) })}
        </p>
      ) : (
        <fieldset className="flex flex-col gap-1">
          <legend className="mb-1 text-sm font-medium text-fg">{t("bookings.summary.durationLabel")}</legend>
          <div className="flex flex-wrap gap-1.5">
            {p.opciones.map((n) => (
              <label
                key={n}
                className="cursor-pointer rounded-control border border-border-strong bg-surface px-2.5 py-1 text-sm text-fg transition-colors duration-(--dur-fast) has-checked:border-accent has-checked:bg-accent has-checked:text-on-accent has-focus-visible:outline-2 has-focus-visible:outline-focus hover:bg-hover"
              >
                <input
                  type="radio"
                  name="duracion"
                  className="sr-only"
                  checked={p.cantidad === n}
                  onChange={() => p.onCantidad(n)}
                />
                <span className="num">{span(minutos(n))}</span>
              </label>
            ))}
          </div>
        </fieldset>
      )}

      <Field
        id="bk-party"
        label={t("bookings.summary.party")}
        hint={t("bookings.summary.partyHint", { n: p.tope })}
        error={personasMal ? { key: "bookings.error.partySizeN", params: { n: p.tope } } : null}
      >
        <input
          id="bk-party"
          type="number"
          inputMode="numeric"
          min={1}
          max={p.tope}
          value={Number.isNaN(p.personas) ? "" : p.personas}
          aria-invalid={personasMal || undefined}
          aria-describedby={describedBy("bk-party", true, personasMal)}
          onChange={(e) => p.onPersonas(e.target.valueAsNumber)}
          className={cn(FIELD, "num w-28")}
        />
      </Field>

      {p.cantidad > 0 ? (
        <div className="flex flex-col gap-1 rounded-control bg-sunken p-2">
          <p className="flex flex-wrap items-center gap-1.5 text-sm font-medium text-fg">
            {t("bookings.condition.title")}
            <Tag tone={tono}>{nivel ? t(LEVEL_KEY[nivel]) : t("bookings.level.insufficient")}</Tag>
            <span className="text-xs font-normal text-fg-3">{t("bookings.condition.orientative")}</span>
          </p>
          <p className="text-xs text-fg-2">{sinDatos ? t("bookings.level.insufficientHint") : t(consejo)}</p>
        </div>
      ) : null}

      {p.cantidad > 0 ? (
        <label className="flex items-center gap-2 text-sm text-fg">
          <input
            type="checkbox"
            checked={p.repeat}
            onChange={(e) => p.onRepeat(e.target.checked)}
            className="size-4 accent-accent"
          />
          {t("bookings.series.repeat")}
        </label>
      ) : null}
      {p.repeat && p.cantidad > 0 ? p.series(minutos(p.cantidad), personasMal) : null}

      {p.error && !p.repeat ? <Notice kind="error" message={p.error} /> : null}

      <div className={cn("flex flex-wrap gap-2", p.repeat && p.cantidad > 0 && "hidden")}>
        <Button disabled={p.busy || !p.cantidad || personasMal} onClick={p.onConfirm}>
          <CalendarCheck size={14} aria-hidden="true" />
          {p.busy ? t("bookings.summary.confirming") : t("bookings.summary.confirm")}
        </Button>
        <Button variant="ghost" onClick={p.onClear}>
          {t("bookings.summary.clear")}
        </Button>
      </div>
    </div>
  );
}

export function Reglas({ policy }: { policy: BookingPolicy }) {
  const filas: string[] = [
    t("bookings.rules.slot", { span: span(policy.slot_minutes) }),
    t("bookings.rules.duration", { min: span(policy.min_minutes), max: span(policy.max_minutes) }),
    policy.max_advance_days > 0
      ? t("bookings.rules.advance", { n: policy.max_advance_days })
      : t("bookings.rules.advanceToday"),
    t("bookings.rules.active", { n: policy.max_active_per_user }),
    ...(policy.max_per_day_per_user ? [t("bookings.rules.daily", { n: policy.max_per_day_per_user })] : []),
    policy.cancel_deadline_minutes > 0
      ? t("bookings.rules.cancel", { span: span(policy.cancel_deadline_minutes) })
      : t("bookings.rules.cancelAny"),
  ];
  return (
    <ul className="flex flex-col gap-1 text-sm text-fg-2">
      {filas.map((f) => (
        <li key={f} className="flex gap-2">
          <span aria-hidden="true" className="mt-2 size-1 shrink-0 rounded-full bg-fg-3" />
          {f}
        </li>
      ))}
    </ul>
  );
}

export function Proximas({
  lista,
  now,
  hora,
  tz,
}: {
  lista: Reservation[];
  now: number;
  hora: (iso: string) => string;
  tz: string;
}) {
  const proximas = splitMine(lista, now).upcoming.slice(0, 3);
  if (proximas.length === 0)
    return (
      <p className="flex items-center gap-2 text-sm text-fg-2">
        <CalendarX2 size={14} aria-hidden="true" className="text-fg-3" />
        {t("bookings.upcoming.empty")}
      </p>
    );
  return (
    <ul className="flex flex-col divide-y divide-border">
      {proximas.map((r) => (
        <li key={r.reservation_id} className="flex items-center justify-between gap-2 py-1.5 text-sm">
          <span className="min-w-0">
            <span className="block text-fg first-letter:uppercase">
              {formatDay(zoneDate(Date.parse(r.starts_at), tz), "short")}
            </span>
            <span className="num block text-fg-2">
              {t("bookings.summary.range", { from: hora(r.starts_at), to: hora(r.ends_at) })}
            </span>
          </span>
          <StatusTag status={r.status} ongoing={Date.parse(r.starts_at) <= now} releaseReason={r.release_reason} />
        </li>
      ))}
    </ul>
  );
}
