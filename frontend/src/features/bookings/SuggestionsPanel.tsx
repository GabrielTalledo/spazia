// Mejores horarios para una reserva propia (FE-13): hasta tres franjas con mejor condición prevista. Solo informa:
// «Ver ese día» lleva a Reservar; la reserva no cambia.
import { ArrowRight } from "lucide-react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { t } from "../../i18n";
import type { Reservation } from "./api";
import { LEVEL_KEY } from "./BookSide";
import { describeError, formatDay, formatTime, LEVEL_TONE, zoneDate } from "./model";
import { Notice, Tag } from "./parts";
import { severityLevel, useSuggestions } from "./suggestions";

interface Props {
  reservation: Reservation;
  tz: string;
  hour12: boolean;
  onClose: () => void;
}

export function SuggestionsPanel({ reservation, tz, hour12, onClose }: Props) {
  const consulta = useSuggestions(reservation.space_id, reservation.reservation_id);
  const { espacios } = useSpaces();
  const [, setParams] = useSearchParams();
  const hora = (iso: string) => formatTime(iso, tz, hour12);
  const datos = consulta.data;

  const ver = (fecha: string) => {
    const slug = espacios.find((e) => e.space_id === reservation.space_id)?.slug;
    setParams((p) => {
      const n = new URLSearchParams(p);
      n.delete("tab");
      n.set("day", fecha);
      if (slug) n.set(SPACE_PARAM, slug);
      return n;
    });
  };
  const nivel = (severidad: number) => {
    const l = severityLevel(severidad);
    return <Tag tone={LEVEL_TONE[l]}>{t(LEVEL_KEY[l])}</Tag>;
  };

  return (
    <section
      aria-label={t("bookings.suggest.title")}
      onKeyDown={(e) => {
        if (e.key === "Escape") onClose();
      }}
      className="flex flex-col gap-2 rounded-control bg-sunken p-2 datum-flash"
    >
      <div>
        <h3 className="text-sm font-semibold text-fg">{t("bookings.suggest.title")}</h3>
        <p className="num text-xs text-fg-2 first-letter:uppercase">
          {t("bookings.when", {
            day: formatDay(zoneDate(Date.parse(reservation.starts_at), tz), "long"),
            time: t("bookings.summary.range", {
              from: hora(reservation.starts_at),
              to: hora(reservation.ends_at),
            }),
          })}
        </p>
      </div>
      {consulta.status === "pending" ? (
        <p role="status" className="text-sm text-fg-2">
          {t("bookings.suggest.loading")}
        </p>
      ) : consulta.status === "error" || !datos ? (
        <Notice kind="error" message={describeError(consulta.error)} />
      ) : (
        <>
          {datos.current_severity !== null ? (
            <p className="flex flex-wrap items-center gap-1.5 text-sm text-fg-2">
              {t("bookings.suggest.current")} {nivel(datos.current_severity)}
            </p>
          ) : null}
          {datos.items.length === 0 ? (
            <p className="text-sm text-fg-2" role="status">
              {t(datos.reason === "no_forecast" ? "bookings.suggest.noForecast" : "bookings.suggest.none")}
            </p>
          ) : (
            <ul className="flex flex-col gap-1">
              {datos.items.map((s) => {
                const fecha = zoneDate(Date.parse(s.starts_at), tz);
                const rotulo = `${formatDay(fecha, "short")}, ${t("bookings.summary.range", { from: hora(s.starts_at), to: hora(s.ends_at) })}`;
                return (
                  <li
                    key={s.starts_at}
                    className="flex flex-wrap items-center justify-between gap-2 rounded-inner bg-surface px-2 py-1"
                  >
                    <span className="num text-sm text-fg">{rotulo}</span>
                    <span className="flex items-center gap-2">
                      {nivel(s.expected_severity)}
                      <Button
                        variant="ghost"
                        aria-label={t("bookings.suggest.seeFor", { day: rotulo })}
                        onClick={() => ver(fecha)}
                      >
                        {t("bookings.suggest.see")}
                        <ArrowRight size={14} aria-hidden="true" />
                      </Button>
                    </span>
                  </li>
                );
              })}
            </ul>
          )}
          <p className="text-xs text-fg-3">{t("bookings.suggest.hint")}</p>
        </>
      )}
      <Button variant="ghost" className="self-start" onClick={onClose}>
        {t("bookings.suggest.close")}
      </Button>
    </section>
  );
}
