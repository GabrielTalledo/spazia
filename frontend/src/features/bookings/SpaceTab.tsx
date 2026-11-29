// Reservas del espacio por día para el operador y el administrador: cancelan una reserva vigente (la franja se libera) y registran la
// llegada si el espacio la pide (FE-06).
// Base: ReservasBoard del MVP, reducido a la lista del día con su acción.
import { CalendarX2, ChevronLeft, ChevronRight, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import { useSpaceReservations } from "./hooks";
import { addDays, formatDay } from "./model";
import { FIELD } from "./parts";
import { ReservationTable } from "./ReservationTable";

interface Props {
  spaceId: string;
  tz: string;
  now: number;
  day: string;
  onDay: (fecha: string) => void;
  arrivals: boolean;
}

export function SpaceTab({ spaceId, tz, now, day, onDay, arrivals }: Props) {
  const lista = useSpaceReservations(spaceId, day, tz);
  const filas = [...(lista.data ?? [])].sort((a, b) => Date.parse(a.starts_at) - Date.parse(b.starts_at));
  const n = filas.length;

  return (
    <Module
      title={formatDay(day, "long")}
      className="[&_h2]:first-letter:uppercase"
      actions={
        <div className="flex items-center gap-1">
          <Button
            variant="ghost"
            size="icon"
            aria-label={t("bookings.space.prevDay")}
            onClick={() => onDay(addDays(day, -1))}
          >
            <ChevronLeft size={14} aria-hidden="true" />
          </Button>
          <input
            type="date"
            aria-label={t("bookings.space.dayLabel")}
            value={day}
            onChange={(e) => e.target.value && onDay(e.target.value)}
            className={cn(FIELD, "num")}
          />
          <Button
            variant="ghost"
            size="icon"
            aria-label={t("bookings.space.nextDay")}
            onClick={() => onDay(addDays(day, 1))}
          >
            <ChevronRight size={14} aria-hidden="true" />
          </Button>
        </div>
      }
    >
      {lista.status === "pending" ? (
        <Skeleton className="h-40" />
      ) : lista.status === "error" ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("bookings.loadError.title")}
          hint={t("bookings.loadError.hint")}
          action={<Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
        />
      ) : n === 0 ? (
        <div className="flex items-start gap-2 py-2">
          <CalendarX2 size={16} aria-hidden="true" className="mt-0.5 text-fg-3" />
          <div>
            <p className="text-base font-medium text-fg">{t("bookings.space.emptyTitle")}</p>
            <p className="text-sm text-fg-2">{t("bookings.space.emptyHint")}</p>
          </div>
        </div>
      ) : (
        <>
          <p className="text-sm text-fg-2" aria-live="polite">
            {n === 1 ? t("bookings.space.count.one") : t("bookings.space.count.other", { n })}
          </p>
          <ReservationTable
            rows={filas}
            caption={t("bookings.table.caption.space")}
            tz={tz}
            now={now}
            staff
            showDay={false}
            arrivals={arrivals}
          />
        </>
      )}
    </Module>
  );
}
