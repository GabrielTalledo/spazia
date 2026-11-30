// Vista diaria: la rejilla de un solo día y el acceso a reservarlo. Base: DayView del MVP.
import { CalendarPlus } from "lucide-react";
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { TimeGrid, type TimeGridProps } from "./TimeGrid";

export function DayView({ bookHref, ...grid }: Omit<TimeGridProps, "onOpenDay"> & { bookHref: string | null }) {
  const vacio = grid.items.length === 0;
  return (
    <div className="flex min-w-0 flex-col gap-2 xl:flex-auto">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p className="text-sm text-fg-2">{vacio ? t("events.day.free") : ""}</p>
        {bookHref ? (
          <Button asChild variant="outline">
            <Link to={bookHref}>
              <CalendarPlus size={14} aria-hidden="true" />
              {t("events.bookDay")}
            </Link>
          </Button>
        ) : null}
      </div>
      <TimeGrid {...grid} />
    </div>
  );
}
