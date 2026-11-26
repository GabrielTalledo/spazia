// Módulo del panel «Franjas libres hoy» (FE-01): cuántas quedan y las próximas horas libres, con acceso a reservar.
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { SPACE_PARAM, useActiveSpace } from "../../app/useSpaces";
import { registerMessages, t } from "../../i18n";
import { Module, ModuleNote } from "../../routes/panel/Module";
import { usePrefs } from "../../theme/usePrefs";
import { useAvailability, useBookingSpace, useNow } from "./hooks";
import { bookingsMessages } from "./messages";
import { formatTime, zoneDate } from "./model";

registerMessages(bookingsMessages);

export default function FreeToday() {
  const space = useActiveSpace();
  const { tz } = useBookingSpace();
  const now = useNow();
  const hour12 = usePrefs().hourFormat === "12h";
  const hoy = zoneDate(now, tz);
  const disponibilidad = useAvailability(space.space_id, hoy);
  const libres = (disponibilidad.data?.slots ?? []).filter((s) => s.status === "free" && Date.parse(s.starts_at) > now);
  const ir = (
    <Button variant="outline" asChild>
      <Link to={{ pathname: "/bookings", search: `?${SPACE_PARAM}=${encodeURIComponent(space.slug)}` }}>
        {t("bookings.panel.go")}
      </Link>
    </Button>
  );

  return (
    <Module title={t("bookings.panel.title")} actions={libres.length > 0 ? ir : undefined}>
      {disponibilidad.status === "pending" ? (
        <Skeleton className="h-12" />
      ) : disponibilidad.status === "error" ? (
        <ModuleNote title={t("bookings.loadError.title")} hint={t("bookings.loadError.hint")} />
      ) : libres.length === 0 ? (
        <ModuleNote title={t("bookings.panel.none")} action={ir} />
      ) : (
        <div className="flex flex-col gap-2">
          <p className="text-sm text-fg-2">
            {libres.length === 1
              ? t("bookings.slots.freeCount.one")
              : t("bookings.slots.freeCount.other", { n: libres.length })}
          </p>
          <ul className="flex flex-wrap gap-1.5">
            {libres.slice(0, 6).map((s) => (
              <li
                key={s.starts_at}
                className="num rounded-chip border border-border border-l-4 border-l-ok bg-surface px-2 py-0.5 text-sm text-fg"
              >
                {formatTime(s.starts_at, tz, hour12)}
              </li>
            ))}
          </ul>
        </div>
      )}
    </Module>
  );
}
