// Tabla de reservas con cancelación en línea (FE-03): la persona cancela antes del plazo; el personal, mientras esté vigente.
// La franja se libera al instante porque la cancelación invalida la disponibilidad del espacio. La persona puede pedir
// mejores horarios (FE-13) y el personal registra la llegada si el espacio la pide (FE-06). Base: MisReservas y CancelarDialog del MVP.
import { useRef, useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { usePrefs } from "../../theme/usePrefs";
import type { Reservation } from "./api";
import { useCancelReservation, useCheckIn } from "./hooks";
import { cancelState, describeError, formatDay, formatTime, zoneDate, type Message } from "./model";
import { ConfirmInline, Notice, StatusTag, Tag } from "./parts";
import { SuggestionsPanel } from "./SuggestionsPanel";

interface Props {
  rows: Reservation[];
  caption: string;
  tz: string;
  now: number;
  staff: boolean;
  showSpace?: boolean;
  showDay?: boolean;
  /** Plazo de cancelación por espacio, si se conoce; el servidor sigue decidiendo. */
  deadlineFor?: (r: Reservation) => number | undefined;
  cancellable?: boolean;
  /** El personal registra la llegada (la política del espacio lo pide). */
  arrivals?: boolean;
}

/** La llegada se puede registrar desde media hora antes del inicio y hasta que la reserva termine. */
const ARRIVAL_LEAD_MS = 30 * 60_000;

export function ReservationTable({
  rows,
  caption,
  tz,
  now,
  staff,
  showSpace = false,
  showDay = true,
  deadlineFor,
  cancellable = true,
  arrivals = false,
}: Props) {
  const hour12 = usePrefs().hourFormat === "12h";
  const hora = (iso: string) => formatTime(iso, tz, hour12);
  const cancelar = useCancelReservation();
  const llegar = useCheckIn();
  const [sugiriendo, setSugiriendo] = useState<string | null>(null);
  const [abierta, setAbierta] = useState<string | null>(null);
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const disparadores = useRef<Record<string, HTMLButtonElement | null>>({});
  const columnas = 3 + (showSpace ? 1 : 0) + (showDay ? 1 : 0) + (cancellable ? 1 : 0);
  const sugerida = rows.find((r) => r.reservation_id === sugiriendo);

  const cerrar = (id: string) => {
    setAbierta(null);
    disparadores.current[id]?.focus();
  };
  const registrar = (r: Reservation) =>
    llegar.mutate(
      { spaceId: r.space_id, reservationId: r.reservation_id },
      {
        onSuccess: () => setAviso({ kind: "ok", message: { key: "bookings.checkIn.done" } }),
        onError: (e) => setAviso({ kind: "error", message: describeError(e) }),
      },
    );
  const ejecutar = (r: Reservation) =>
    cancelar.mutate(
      { spaceId: r.space_id, reservationId: r.reservation_id },
      {
        onSuccess: () => setAviso({ kind: "ok", message: { key: "bookings.cancel.done" } }),
        onError: (e) => setAviso({ kind: "error", message: describeError(e) }),
        onSettled: () => setAbierta(null),
      },
    );

  return (
    <div className="flex flex-col gap-2">
      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
      <div role="region" aria-label={caption} tabIndex={0} className="overflow-x-auto rounded-inner">
        <table className="w-full border-collapse text-sm max-sm:block sm:min-w-[30rem]">
          <caption className="sr-only">{caption}</caption>
          {/* A 390 px cada reserva es un bloque: los datos en una línea y las acciones debajo, sin desplazar de lado. */}
          <thead className="max-sm:sr-only">
            <tr className="border-b border-border text-left text-xs text-fg-2">
              {showDay ? (
                <th scope="col" className="py-1.5 pr-3 font-medium">
                  {t("bookings.col.day")}
                </th>
              ) : null}
              <th scope="col" className="py-1.5 pr-3 font-medium">
                {t("bookings.col.time")}
              </th>
              {showSpace ? (
                <th scope="col" className="py-1.5 pr-3 font-medium">
                  {t("bookings.col.space")}
                </th>
              ) : null}
              <th scope="col" className="py-1.5 pr-3 font-medium">
                {t("bookings.col.party")}
              </th>
              <th scope="col" className="py-1.5 pr-3 font-medium">
                {t("bookings.col.status")}
              </th>
              {cancellable ? (
                <th scope="col" className="py-1.5 text-right font-medium">
                  <span className="sr-only">{t("bookings.col.action")}</span>
                </th>
              ) : null}
            </tr>
          </thead>
          <tbody className="max-sm:block">
            {rows.map((r) => {
              const dia = zoneDate(Date.parse(r.starts_at), tz);
              const estado = cancelState(r, now, deadlineFor?.(r), staff);
              const enCurso = Date.parse(r.starts_at) <= now && Date.parse(r.ends_at) > now;
              const id = `cx-${r.reservation_id}`;
              return [
                <tr
                  key={r.reservation_id}
                  className="h-(--row-h) border-b border-border transition-colors hover:bg-hover max-sm:flex max-sm:flex-wrap max-sm:items-center max-sm:py-1"
                >
                  {showDay ? (
                    <td className="py-1 pr-3 text-fg first-letter:uppercase">{formatDay(dia, "short")}</td>
                  ) : null}
                  <td className="num py-1 pr-3 whitespace-nowrap text-fg">
                    {t("bookings.summary.range", { from: hora(r.starts_at), to: hora(r.ends_at) })}
                  </td>
                  {showSpace ? <td className="py-1 pr-3 text-fg-2">{r.space_name ?? ""}</td> : null}
                  <td className="num py-1 pr-3 text-fg-2">
                    {r.party_size === 1 ? t("bookings.party.one") : t("bookings.party.other", { n: r.party_size })}
                  </td>
                  <td className="py-1 pr-3">
                    <StatusTag status={r.status} ongoing={enCurso} releaseReason={r.release_reason} />
                    {r.checked_in_at && r.status === "confirmed" ? (
                      <Tag tone="ok" className="ml-1">
                        {t("bookings.status.checkedIn")}
                      </Tag>
                    ) : null}
                  </td>
                  {cancellable ? (
                    <td className="py-1 text-right whitespace-nowrap max-sm:flex max-sm:basis-full max-sm:flex-wrap max-sm:items-center max-sm:justify-end">
                      {arrivals &&
                      r.status === "confirmed" &&
                      !r.checked_in_at &&
                      now >= Date.parse(r.starts_at) - ARRIVAL_LEAD_MS &&
                      now < Date.parse(r.ends_at) ? (
                        <Button
                          variant="outline"
                          disabled={llegar.isPending}
                          aria-label={t("bookings.checkIn.actionFor", { time: hora(r.starts_at) })}
                          onClick={() => {
                            setAviso(null);
                            registrar(r);
                          }}
                        >
                          {t("bookings.checkIn.action")}
                        </Button>
                      ) : null}
                      {!staff && r.status === "confirmed" && Date.parse(r.starts_at) > now ? (
                        <Button
                          ref={(el) => {
                            disparadores.current[`s-${r.reservation_id}`] = el;
                          }}
                          variant="ghost"
                          aria-label={t("bookings.suggest.actionFor", { time: hora(r.starts_at) })}
                          aria-expanded={sugiriendo === r.reservation_id}
                          onClick={() => setSugiriendo((v) => (v === r.reservation_id ? null : r.reservation_id))}
                        >
                          {t("bookings.suggest.action")}
                        </Button>
                      ) : null}
                      {estado.allowed ? (
                        <Button
                          ref={(el) => {
                            disparadores.current[r.reservation_id] = el;
                          }}
                          variant="ghost"
                          aria-label={t("bookings.cancel.actionFor", {
                            day: formatDay(dia, "long"),
                            time: hora(r.starts_at),
                          })}
                          aria-expanded={abierta === r.reservation_id}
                          onClick={() => {
                            setAviso(null);
                            setAbierta(r.reservation_id);
                          }}
                        >
                          {t("bookings.cancel.action")}
                        </Button>
                      ) : estado.reason ? (
                        <span className="text-xs text-fg-3">{t(estado.reason)}</span>
                      ) : null}
                    </td>
                  ) : null}
                </tr>,
                abierta === r.reservation_id ? (
                  <tr key={`${r.reservation_id}-c`} className="max-sm:block">
                    <td colSpan={columnas} className="py-2 max-sm:block">
                      <ConfirmInline
                        id={id}
                        title={t("bookings.cancel.confirmTitle")}
                        body={t(staff ? "bookings.cancel.confirmBodyStaff" : "bookings.cancel.confirmBody")}
                        confirm={t("bookings.cancel.confirm")}
                        keep={t("bookings.cancel.keep")}
                        busy={cancelar.isPending}
                        onConfirm={() => ejecutar(r)}
                        onKeep={() => cerrar(r.reservation_id)}
                      />
                    </td>
                  </tr>
                ) : null,
              ];
            })}
          </tbody>
        </table>
      </div>
      {/* Fuera de la tabla: a 390 px el panel conserva el ancho de la pantalla aunque la tabla se desplace. */}
      {sugerida ? (
        <SuggestionsPanel
          key={sugerida.reservation_id}
          reservation={sugerida}
          tz={tz}
          hour12={hour12}
          onClose={() => {
            setSugiriendo(null);
            disparadores.current[`s-${sugerida.reservation_id}`]?.focus();
          }}
        />
      ) : null}
    </div>
  );
}
