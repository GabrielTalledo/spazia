// Detalle de un evento (FE-10, FE-05): cupos, inscripción, baja con confirmación, lista de espera y su oferta; para el
// personal, editar, inscritos y asistencia. Se abre con `?event=` y devuelve el foco al cerrar.
import { BellPlus, CalendarCheck, Pencil } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { describeError, formatDay, formatTime, zoneDate, type Message } from "../bookings/model";
import { ConfirmInline, Notice, Tag } from "../bookings/parts";
import { useJoinWaitlist, useWaitlistAction, type WaitlistEntry } from "../bookings/waitlist";
import type { EventRegistration, SpaceEvent } from "./api";
import { EventStaff } from "./EventStaff";
import { rangeLabel } from "./schedule";
import { useCancelRegistration, useRegister } from "./hooks";
import { seatsLabel, standing } from "./model";
import { Overlay } from "./Overlay";

interface Props {
  event: SpaceEvent | null;
  /** La URL pide un evento que no está entre los cargados. */
  missing: boolean;
  spaceId: string;
  tz: string;
  hour12: boolean;
  now: number;
  staff: boolean;
  waitlistEnabled: boolean;
  registrations: EventRegistration[];
  waitlist: WaitlistEntry[];
  onClose: () => void;
  onEdit: (e: SpaceEvent) => void;
}

function Actions({ p, event }: { p: Props; event: SpaceEvent }) {
  const id = event.event_id ?? "";
  const inscribir = useRegister(p.spaceId);
  const darBaja = useCancelRegistration(p.spaceId);
  const unirse = useJoinWaitlist();
  const accion = useWaitlistAction();
  const [confirmar, setConfirmar] = useState(false);
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const estado = standing(event, p.registrations, p.waitlist, p.waitlistEnabled, p.now);

  const alTerminar = (ok: Message) => ({
    onSuccess: () => setAviso({ kind: "ok", message: ok }),
    onError: (e: unknown) => setAviso({ kind: "error", message: describeError(e) }),
  });
  const actuar = (entry: WaitlistEntry, action: "accept" | "leave") =>
    accion.mutate(
      { entry, action },
      alTerminar({ key: action === "accept" ? "bookings.wait.accepted" : "bookings.wait.leftDone" }),
    );

  return (
    <div className="flex flex-col gap-2">
      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}

      {estado.kind === "registered" ? (
        <>
          <p className="flex items-center gap-1.5 text-sm text-fg">
            <Tag tone="accent">{t("events.state.registered")}</Tag>
          </p>
          {estado.canCancel && !confirmar ? (
            <Button variant="outline" className="self-start" onClick={() => setConfirmar(true)}>
              {t("events.unregister")}
            </Button>
          ) : null}
          {confirmar ? (
            <ConfirmInline
              id={`ev-${id}`}
              title={t("events.unregisterTitle")}
              body={t("events.unregisterBody")}
              confirm={t("events.unregister")}
              keep={t("events.unregisterKeep")}
              busy={darBaja.isPending}
              onKeep={() => setConfirmar(false)}
              onConfirm={() =>
                darBaja.mutate(
                  { eventId: id, registrationId: estado.registration.registration_id },
                  { ...alTerminar({ key: "events.unregistered" }), onSettled: () => setConfirmar(false) },
                )
              }
            />
          ) : null}
        </>
      ) : null}

      {estado.kind === "open" ? (
        <Button
          className="self-start"
          disabled={inscribir.isPending}
          onClick={() => inscribir.mutate(id, alTerminar({ key: "events.registeredDone" }))}
        >
          <CalendarCheck size={14} aria-hidden="true" />
          {inscribir.isPending ? t("events.registering") : t("events.register")}
        </Button>
      ) : null}

      {estado.kind === "full" ? (
        <>
          <p className="text-sm text-fg-2">{t(estado.canWait ? "events.full.wait" : "events.full.noWait")}</p>
          {estado.canWait ? (
            <Button
              className="self-start"
              disabled={unirse.isPending}
              onClick={() =>
                unirse.mutate({ spaceId: p.spaceId, body: { event_id: id } }, alTerminar({ key: "events.waitJoined" }))
              }
            >
              <BellPlus size={14} aria-hidden="true" />
              {unirse.isPending ? t("bookings.wait.joining") : t("bookings.wait.join")}
            </Button>
          ) : null}
        </>
      ) : null}

      {estado.kind === "waiting" || estado.kind === "offered" ? (
        <>
          <p className="text-sm text-fg">
            {estado.kind === "offered"
              ? t("bookings.wait.status.offered")
              : estado.entry.position
                ? t("bookings.wait.status.waitingPosition", { n: estado.entry.position })
                : t("bookings.wait.status.waiting")}
          </p>
          {estado.kind === "offered" && estado.entry.offer_expires_at ? (
            <p className="text-sm text-fg-2">
              {t("events.offerUntil", { time: formatTime(estado.entry.offer_expires_at, p.tz, p.hour12) })}
            </p>
          ) : null}
          <div className="flex flex-wrap gap-2">
            {estado.kind === "offered" ? (
              <Button disabled={accion.isPending} onClick={() => actuar(estado.entry, "accept")}>
                {t("bookings.wait.accept")}
              </Button>
            ) : null}
            <Button variant="ghost" disabled={accion.isPending} onClick={() => actuar(estado.entry, "leave")}>
              {t(estado.kind === "offered" ? "bookings.wait.decline" : "bookings.wait.leave")}
            </Button>
          </div>
        </>
      ) : null}

      {estado.kind === "closed" ? (
        <p className="rounded-control bg-sunken p-2 text-sm text-fg-2">{t(estado.reason)}</p>
      ) : null}
    </div>
  );
}

export function EventSheet(p: Props) {
  const { event } = p;
  if (!event && !p.missing) return null;
  const cupos = event ? seatsLabel(event) : null;
  const terminado = event ? Date.parse(event.ends_at) <= p.now : false;

  return (
    <Overlay
      variant="side"
      title={event ? event.title : t("events.missing.title")}
      descriptionClass={event ? "num first-letter:uppercase" : undefined}
      description={
        event
          ? t("bookings.when", {
              day: formatDay(zoneDate(Date.parse(event.starts_at), p.tz), "long"),
              time: rangeLabel(Date.parse(event.starts_at), Date.parse(event.ends_at), p.tz, p.hour12),
            })
          : t("events.missing.hint")
      }
      onClose={p.onClose}
    >
      {event && cupos ? (
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap gap-1.5">
            <Tag tone={event.seats_left === 0 ? "warn" : "ok"}>{t(cupos.key, cupos.params)}</Tag>
            {p.staff ? <Tag tone="nodata">{t(event.is_public ? "events.public" : "events.private")}</Tag> : null}
          </div>
          {event.description ? <p className="text-sm whitespace-pre-line text-fg">{event.description}</p> : null}
          <Actions key={event.event_id} p={p} event={event} />
          {p.staff && event.event_id ? (
            <>
              {terminado ? null : (
                <Button variant="outline" className="self-start" onClick={() => p.onEdit(event)}>
                  <Pencil size={14} aria-hidden="true" />
                  {t("events.edit")}
                </Button>
              )}
              <EventStaff spaceId={p.spaceId} eventId={event.event_id} ended={terminado} />
            </>
          ) : null}
        </div>
      ) : null}
    </Overlay>
  );
}
