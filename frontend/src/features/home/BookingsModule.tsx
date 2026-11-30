// Próximas tres reservas de la persona (FE-99). Importado del MVP (reservas/UpcomingList) y adaptado: tokens y catálogo
// de Spazia, hora de Lima, sin eventos ajenos ni nombres de terceros, y filas que llevan a «Reservas».
import { CalendarCheck } from "lucide-react";
import { Link } from "react-router";
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import { formatDay, splitMine, zoneDate } from "../bookings/model";
import { Module } from "../notifications/parts";
import { useMyReservations } from "./api";
import { Empty, Failed, Loading, ModuleLink } from "./parts";
import { formatClock } from "../../lib/datetime";

const TZ = "America/Lima";

const detail = (r: { starts_at: string; ends_at: string; party_size: number }, dia: string) => {
  const horas = `${formatClock(r.starts_at, { tz: TZ })}–${formatClock(r.ends_at, { tz: TZ })}`;
  const gente = r.party_size === 1 ? t("home.bookings.person") : t("home.bookings.people", { n: r.party_size });
  return `${formatDay(dia, "short")}, ${horas} · ${gente}`;
};

export function BookingsModule() {
  const reservas = useMyReservations();
  const ahora = useNow();
  const proximas = splitMine(reservas.data ?? [], ahora).upcoming.slice(0, 3);
  return (
    <Module
      title={t("home.bookings")}
      icon={CalendarCheck}
      action={<ModuleLink to="/bookings">{t("home.bookings.all")}</ModuleLink>}
    >
      {reservas.status === "pending" ? (
        <Loading />
      ) : reservas.status === "error" ? (
        <Failed text={t("home.bookings.error")} onRetry={() => void reservas.refetch()} />
      ) : proximas.length === 0 ? (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Empty title={t("home.bookings.empty")} hint={t("home.bookings.emptyHint")} />
          <ModuleLink to="/bookings">{t("home.bookings.reserve")}</ModuleLink>
        </div>
      ) : (
        <ul className="grid gap-1">
          {proximas.map((r) => {
            const dia = zoneDate(Date.parse(r.starts_at), TZ);
            const enCurso = Date.parse(r.starts_at) <= ahora;
            return (
              <li key={r.reservation_id}>
                <Link
                  to="/bookings"
                  className="flex items-center gap-2 rounded-control p-1 transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none"
                >
                  {/* Día, número y mes: «mar. 1» sola se lee como martes o como marzo. */}
                  <span className="flex min-h-11 w-11 shrink-0 flex-col items-center justify-center rounded-control bg-accent-soft py-0.5">
                    <span className="text-xs leading-none text-fg-2">{formatDay(dia, "weekday")}</span>
                    <span className="num text-base leading-tight font-semibold text-fg">
                      {formatDay(dia, "number")}
                    </span>
                    <span className="text-xs leading-none text-fg-2">{formatDay(dia, "month")}</span>
                  </span>
                  <span className="grid min-w-0 flex-1">
                    <span className="truncate text-sm font-medium text-fg">{r.space_name}</span>
                    <span className="num truncate text-xs text-fg-2">{detail(r, dia)}</span>
                  </span>
                  {enCurso ? <Badge tone="ok">{t("home.bookings.now")}</Badge> : null}
                </Link>
              </li>
            );
          })}
        </ul>
      )}
    </Module>
  );
}
