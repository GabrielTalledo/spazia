// Aviso de fechas que no se pudieron reservar en una serie (FE-07): cada una con su motivo en palabras. Base:
// ConflictBanner del MVP, que pasó de «franja ocupada» a la lista de fechas en conflicto.
import { CalendarX2 } from "lucide-react";
import { t } from "../../i18n";
import { formatDay, formatTime, zoneDate } from "./model";
import { conflictKey, type Occurrence } from "./series";

export function ConflictBanner({ items, tz, hour12 }: { items: Occurrence[]; tz: string; hour12: boolean }) {
  if (items.length === 0) return null;
  return (
    <div role="status" className="flex flex-col gap-1.5 rounded-control bg-warn-bg p-2 text-sm text-warn-fg">
      <p className="flex items-center gap-2 font-medium">
        <CalendarX2 size={14} aria-hidden="true" className="shrink-0" />
        {items.length === 1
          ? t("bookings.series.conflicts.one")
          : t("bookings.series.conflicts.other", { n: items.length })}
      </p>
      <ul className="flex flex-col gap-0.5 pl-6">
        {items.map((o) => (
          <li key={o.starts_at} className="num">
            {t("bookings.series.line", {
              when: t("bookings.when", {
                day: formatDay(zoneDate(Date.parse(o.starts_at), tz), "short"),
                time: formatTime(o.starts_at, tz, hour12),
              }),
              reason: t(conflictKey(o.conflict_code)),
            })}
          </li>
        ))}
      </ul>
      <p className="pl-6 text-xs">{t("bookings.series.conflictsHint")}</p>
    </div>
  );
}
