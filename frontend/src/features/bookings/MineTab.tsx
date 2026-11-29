// «Mis reservas»: próximas con su estado y cancelación, listas de espera (FE-05), reservas semanales (FE-07),
// exportación al calendario personal (FE-11) e historial de los últimos 30 días. Base: MisReservas del MVP.
import { CalendarPlus, Download, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Module } from "../../routes/panel/Module";
import { MY_RESERVATIONS_ICS, type BookingPolicy } from "./api";
import { useMine } from "./hooks";
import { splitMine } from "./model";
import { ReservationTable } from "./ReservationTable";
import { SeriesPanel } from "./SeriesPanel";
import { WaitlistPanel } from "./WaitlistPanel";

interface Props {
  spaceId: string;
  policy?: BookingPolicy;
  tz: string;
  now: number;
  onBook: () => void;
}

export function MineTab({ spaceId, policy, tz, now, onBook }: Props) {
  const mine = useMine();
  if (mine.status === "pending") return <Skeleton className="h-64" />;
  if (mine.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("bookings.loadError.title")}
        hint={t("bookings.loadError.hint")}
        action={<Button onClick={() => void mine.refetch()}>{t("state.retry")}</Button>}
      />
    );
  const { upcoming, past } = splitMine(mine.data, now);
  const plazo = (r: { space_id: string }) => (r.space_id === spaceId ? policy?.cancel_deadline_minutes : undefined);

  return (
    <div className="flex flex-col gap-(--gap)">
      {upcoming.length === 0 ? (
        <EmptyState
          icon={CalendarPlus}
          title={t("bookings.mine.emptyTitle")}
          hint={t("bookings.mine.emptyHint")}
          action={<Button onClick={onBook}>{t("bookings.mine.emptyAction")}</Button>}
        />
      ) : (
        <Module
          title={t("bookings.mine.upcoming")}
          actions={
            <Button asChild variant="outline">
              <a href={MY_RESERVATIONS_ICS} download>
                <Download size={14} aria-hidden="true" />
                {t("bookings.ics.mine")}
              </a>
            </Button>
          }
        >
          <ReservationTable
            rows={upcoming}
            caption={t("bookings.table.caption.mine")}
            tz={tz}
            now={now}
            staff={false}
            showSpace
            deadlineFor={plazo}
          />
        </Module>
      )}
      <WaitlistPanel tz={tz} now={now} enabled={policy?.waitlist_enabled ?? false} />
      <SeriesPanel tz={tz} now={now} />
      <Module title={t("bookings.mine.past")}>
        {past.length === 0 ? (
          <p className="text-sm text-fg-2">{t("bookings.mine.pastEmpty")}</p>
        ) : (
          <ReservationTable
            rows={past}
            caption={t("bookings.table.caption.past")}
            tz={tz}
            now={now}
            staff={false}
            showSpace
            cancellable={false}
          />
        )}
      </Module>
    </div>
  );
}
