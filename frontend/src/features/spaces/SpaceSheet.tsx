// Ficha del espacio (FE-106): descripción, aforo, horario de la semana con el día de hoy marcado y enlace al centro del contorno.
// Base: AboutModule del panel (misma lista dt/dd) y la ficha del espacio del MVP (feat/panel-moderno).
import { useNow } from "../../routes/panel/hooks/useNow";
import { ExternalLink } from "lucide-react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { centroid, googleMapsUrl, ringOf } from "../map/geo";
import type { Space } from "./api";
import { ForecastCard } from "./Forecast";
import { DAYS, hasNoHours, isAllDay, readHours, showIntervals, todayIn, type Interval } from "./hours";
import { VisitAdviceButton } from "./VisitAdviceButton";

const textoDia = (tramos: readonly Interval[] | undefined) =>
  !tramos?.length ? t("spaces.closed") : isAllDay(tramos) ? t("spaces.allDay") : showIntervals(tramos);

/** `rainAlert`: falso cuando la vista ya muestra la alerta de lluvia junto al mapa. */
export function SpaceSheet({ space, now, rainAlert = true }: { space: Space; now?: number; rainAlert?: boolean }) {
  const reloj = useNow();
  const horario = readHours(space.opening_hours);
  const hoy = todayIn(space.timezone ?? "America/Lima", now ?? reloj);
  const centro = centroid(ringOf(space.boundary_geojson));
  const sinHorario = hasNoHours(horario);
  const textos = DAYS.map((d) => (sinHorario ? t("spaces.noHours") : textoDia(horario[d])));
  // Si los siete días dicen lo mismo, una sola línea «Todos los días: …» en vez de siete iguales.
  const iguales = textos.every((x) => x === textos[0]);
  return (
    <div className="flex flex-col gap-3">
      <p className={cn("text-sm", space.description ? "text-fg" : "text-fg-2")}>
        {space.description || t("spaces.sheet.noDescription")}
      </p>
      <VisitAdviceButton key={space.space_id} spaceId={space.space_id} />
      <ForecastCard spaceId={space.space_id} timezone={space.timezone} alert={rainAlert} />
      <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
        {space.capacity ? (
          <>
            <dt className="text-fg-2">{t("spaces.sheet.capacity")}</dt>
            <dd className="num text-fg">{t("spaces.sheet.capacityValue", { n: space.capacity })}</dd>
          </>
        ) : null}
      </dl>
      <div className="flex flex-col gap-1">
        <h3 className="text-sm font-semibold text-fg">{t("spaces.sheet.hours")}</h3>
        <dl className="grid grid-cols-[auto_1fr] gap-x-3 text-sm">
          {iguales ? (
            <div className="col-span-2 grid grid-cols-subgrid rounded-inner bg-accent-soft px-1.5 py-0.5">
              <dt className="font-semibold text-fg">{t("spaces.everyDay")}</dt>
              <dd className="num text-fg">{textos[0]}</dd>
            </div>
          ) : (
            DAYS.map((d, i) => (
              <div
                key={d}
                className={cn(
                  "col-span-2 grid grid-cols-subgrid rounded-inner px-1.5 py-0.5",
                  d === hoy && "bg-accent-soft",
                )}
              >
                <dt className={cn(d === hoy ? "font-semibold text-fg" : "text-fg-2")}>
                  {t(`spaces.day.${d}`)}
                  {d === hoy ? <span className="sr-only">{`, ${t("spaces.today")}`}</span> : null}
                </dt>
                <dd className="num text-fg">{textos[i]}</dd>
              </div>
            ))
          )}
        </dl>
      </div>
      {centro ? (
        <a
          href={googleMapsUrl(centro)}
          target="_blank"
          rel="noopener noreferrer"
          className="inline-flex w-fit items-center gap-1.5 rounded-control text-sm font-medium text-accent underline-offset-4 hover:underline focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none"
        >
          {t("spaces.sheet.mapsLink")}
          <ExternalLink size={14} aria-hidden="true" />
          <span className="sr-only">{t("spaces.sheet.newTab")}</span>
        </a>
      ) : null}
    </div>
  );
}
