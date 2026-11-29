// Crear o editar un evento (personal): título, horario en la zona del espacio, visibilidad, cupo (vacío = sin límite) e
// inscripción abierta. La franja la valida el servidor contra reservas y cierres.
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Switch } from "../../components/ui/Switch";
import { Textarea } from "../../components/ui/Textarea";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { describeError, wallTime, zonedInstant, zoneDate, type Message } from "../bookings/model";
import { describedBy, Field, FIELD, Notice } from "../bookings/parts";
import type { SpaceEvent } from "./api";
import { useSaveEvent } from "./hooks";
import { validateEvent, type EventDraft, type EventField } from "./model";
import { Overlay } from "./Overlay";

interface Props {
  spaceId: string;
  tz: string;
  today: string;
  /** Evento que se edita; nulo para uno nuevo. */
  event: SpaceEvent | null;
  onClose: () => void;
  onSaved: (eventId: string | undefined) => void;
}

function initial(e: SpaceEvent | null, tz: string, today: string): EventDraft {
  return {
    title: e?.title ?? "",
    description: e?.description ?? "",
    day: e ? zoneDate(Date.parse(e.starts_at), tz) : today,
    from: e ? wallTime(e.starts_at, tz) : "10:00",
    to: e ? wallTime(e.ends_at, tz) : "12:00",
    isPublic: e?.is_public ?? true,
    capacity: typeof e?.capacity === "number" ? String(e.capacity) : "",
    registrationOpen: e?.registration_open ?? true,
  };
}

export function EventForm({ spaceId, tz, today, event, onClose, onSaved }: Props) {
  const [d, setD] = useState(() => initial(event, tz, today));
  const [intentado, setIntentado] = useState(false);
  const [error, setError] = useState<Message | null>(null);
  const guardar = useSaveEvent(spaceId);
  const errores = intentado ? validateEvent(d) : {};

  const poner = <K extends keyof EventDraft>(k: K, v: EventDraft[K]) => {
    setD((x) => ({ ...x, [k]: v }));
    setError(null);
  };
  const aviso = (k: EventField): { key: Key } | null => (errores[k] ? { key: errores[k] } : null);

  const enviar = (ev: FormEvent) => {
    ev.preventDefault();
    setIntentado(true);
    if (Object.keys(validateEvent(d)).length) return;
    guardar.mutate(
      {
        eventId: event?.event_id,
        body: {
          title: d.title.trim(),
          description: d.description.trim() || undefined,
          starts_at: zonedInstant(d.day, d.from, tz),
          ends_at: zonedInstant(d.day, d.to, tz),
          is_public: d.isPublic,
          capacity: d.capacity.trim() ? Number(d.capacity) : null,
          registration_open: d.registrationOpen,
        },
      },
      {
        onSuccess: (guardado) => onSaved(guardado.event_id),
        onError: (e) => setError(describeError(e)),
      },
    );
  };

  const texto = (k: "title" | "day" | "from" | "to" | "capacity", type: string, campo: EventField | null) => ({
    id: `ev-${k}`,
    type,
    value: d[k],
    "aria-invalid": campo && errores[campo] ? true : undefined,
    onChange: (e: { target: { value: string } }) => poner(k, e.target.value),
  });

  return (
    <Overlay
      variant="center"
      title={t(event ? "events.form.editTitle" : "events.form.newTitle")}
      description={t("events.form.description")}
      onClose={onClose}
    >
      <form noValidate onSubmit={enviar} className="flex flex-col gap-3">
        <Field id="ev-title" label={t("events.form.title")} error={aviso("title")}>
          <input
            {...texto("title", "text", "title")}
            data-autofocus
            maxLength={120}
            aria-describedby={describedBy("ev-title", false, Boolean(errores.title))}
            className={FIELD}
          />
        </Field>
        <Field id="ev-desc" label={t("events.form.details")}>
          <Textarea
            id="ev-desc"
            rows={3}
            maxLength={1000}
            value={d.description}
            onChange={(e) => poner("description", e.target.value)}
          />
        </Field>
        <div className="grid grid-cols-2 gap-3 sm:grid-cols-3">
          <Field id="ev-day" label={t("events.form.day")} error={aviso("day")} className="col-span-2 sm:col-span-1">
            <input
              {...texto("day", "date", "day")}
              aria-describedby={describedBy("ev-day", false, Boolean(errores.day))}
              className={cn(FIELD, "num")}
            />
          </Field>
          <Field id="ev-from" label={t("events.form.from")}>
            <input {...texto("from", "time", null)} className={cn(FIELD, "num")} />
          </Field>
          <Field id="ev-to" label={t("events.form.to")} error={aviso("to")}>
            <input
              {...texto("to", "time", "to")}
              aria-describedby={describedBy("ev-to", false, Boolean(errores.to))}
              className={cn(FIELD, "num")}
            />
          </Field>
        </div>
        <Field
          id="ev-capacity"
          label={t("events.form.capacity")}
          hint={t("events.form.capacityHint")}
          error={aviso("capacity")}
        >
          <input
            {...texto("capacity", "number", "capacity")}
            min={1}
            max={10_000}
            inputMode="numeric"
            aria-describedby={describedBy("ev-capacity", true, Boolean(errores.capacity))}
            className={cn(FIELD, "num w-32")}
          />
        </Field>
        <div className="flex flex-col divide-y divide-border border-y border-border">
          {(
            [
              ["isPublic", "events.form.public", "events.form.publicHint"],
              ["registrationOpen", "events.form.open", "events.form.openHint"],
            ] as const
          ).map(([k, rotulo, ayuda]) => (
            <div key={k} className="flex items-start justify-between gap-3 py-2">
              <div className="min-w-0">
                <label htmlFor={`ev-${k}`} className="text-sm font-medium text-fg">
                  {t(rotulo)}
                </label>
                <p id={`ev-${k}-h`} className="text-xs text-fg-3">
                  {t(ayuda)}
                </p>
              </div>
              <Switch
                id={`ev-${k}`}
                checked={d[k]}
                aria-describedby={`ev-${k}-h`}
                onCheckedChange={(v) => poner(k, v)}
              />
            </div>
          ))}
        </div>
        {error ? <Notice kind="error" message={error} /> : null}
        <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
          <Button type="button" variant="ghost" onClick={onClose}>
            {t("events.form.discard")}
          </Button>
          <Button type="submit" disabled={guardar.isPending}>
            {guardar.isPending ? t("events.form.saving") : t(event ? "events.form.save" : "events.form.create")}
          </Button>
        </div>
      </form>
    </Overlay>
  );
}
