// Parte del personal en el detalle de un evento: inscritos (con nombre solo para operador y administrador, INV-05) y,
// terminado el evento, la asistencia medida frente a los inscritos (R22). Sin medición se dice; nunca se muestra cero.
import { Users } from "lucide-react";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { describeError } from "../bookings/model";
import { Notice } from "../bookings/parts";
import { useAttendance, useRegistrants } from "./hooks";

const numero = new Intl.NumberFormat("es-PE", { maximumFractionDigits: 1 });
const porciento = new Intl.NumberFormat("es-PE", { style: "percent", maximumFractionDigits: 0 });

export function EventStaff({ spaceId, eventId, ended }: { spaceId: string; eventId: string; ended: boolean }) {
  const inscritos = useRegistrants(spaceId, eventId, true);
  const asistencia = useAttendance(spaceId, eventId, ended);
  const vigentes = (inscritos.data ?? []).filter((r) => r.status === "registered");
  const medida = asistencia.data;

  return (
    <div className="flex flex-col gap-3 border-t border-border pt-3">
      {ended ? (
        <section className="flex flex-col gap-1">
          <h3 className="text-sm font-semibold text-fg">{t("events.attendance.title")}</h3>
          {asistencia.status === "pending" ? (
            <Skeleton className="h-12" />
          ) : asistencia.status === "error" ? (
            <Notice kind="error" message={describeError(asistencia.error)} />
          ) : !medida || medida.status === "no_measurement" || medida.measured_occupancy === null ? (
            <p className="rounded-control bg-nodata-bg p-2 text-sm text-nodata-fg">{t("events.attendance.none")}</p>
          ) : (
            <>
              <dl className="grid grid-cols-3 gap-2">
                {[
                  [t("events.attendance.registered"), numero.format(medida.registered_count)],
                  [t("events.attendance.measured"), numero.format(medida.measured_occupancy)],
                  [t("events.attendance.ratio"), medida.ratio === null ? "—" : porciento.format(medida.ratio)],
                ].map(([rotulo, valor]) => (
                  <div key={rotulo} className="rounded-inner bg-sunken p-2">
                    <dt className="text-xs text-fg-2">{rotulo}</dt>
                    <dd className="num text-title text-fg">{valor}</dd>
                  </div>
                ))}
              </dl>
              <p className="text-xs text-fg-3">
                {medida.n_captures === 1
                  ? t("events.attendance.n.one")
                  : t("events.attendance.n.other", { n: medida.n_captures })}
              </p>
            </>
          )}
        </section>
      ) : null}

      <section className="flex flex-col gap-1">
        <h3 className="flex items-center gap-1.5 text-sm font-semibold text-fg">
          <Users size={14} aria-hidden="true" />
          {inscritos.status === "success"
            ? t("events.registrants.titleN", { n: vigentes.length })
            : t("events.registrants.title")}
        </h3>
        {inscritos.status === "pending" ? (
          <Skeleton className="h-16" />
        ) : inscritos.status === "error" ? (
          <Notice kind="error" message={describeError(inscritos.error)} />
        ) : vigentes.length === 0 ? (
          <p className="text-sm text-fg-2">{t("events.registrants.empty")}</p>
        ) : (
          <ul className="max-h-48 divide-y divide-border overflow-y-auto" tabIndex={0}>
            {vigentes.map((r) => (
              <li key={r.registration_id} className="py-1 text-sm text-fg">
                {r.display_name || t("events.registrants.unnamed")}
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
