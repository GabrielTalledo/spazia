// Próximos eventos del espacio con su cupo y la inscripción propia; cada fila abre el detalle. Base: UpcomingList del
// MVP, centrado en eventos.
import { PartyPopper } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { prefersLongDate } from "../../lib/datetime";
import { formatDay, zoneDate } from "../bookings/model";
import { Tag } from "../bookings/parts";
import { Module, ModuleNote } from "../../routes/panel/Module";
import type { SpaceEvent } from "./api";
import { monthShort, rangeLabel } from "./schedule";
import { isFull, seatsLabel } from "./model";

interface Props {
  events: SpaceEvent[];
  registered: Set<string>;
  status: "pending" | "error" | "success";
  tz: string;
  hour12: boolean;
  now: number;
  onRetry: () => void;
  onOpen: (eventId: string) => void;
  className?: string;
}

const LIMIT = 8;

export function UpcomingList(p: Props) {
  const proximos = p.events
    .filter((e) => Date.parse(e.ends_at) > p.now)
    .sort((a, b) => Date.parse(a.starts_at) - Date.parse(b.starts_at))
    .slice(0, LIMIT);

  return (
    <Module title={t("events.upcoming.title")} className={p.className}>
      {p.status === "pending" ? (
        <div aria-hidden="true" className="flex flex-col gap-2">
          {[0, 1, 2].map((i) => (
            <Skeleton key={i} className="h-14" />
          ))}
        </div>
      ) : p.status === "error" ? (
        <ModuleNote
          title={t("events.loadError.title")}
          hint={t("events.loadError.hint")}
          action={
            <Button variant="outline" onClick={p.onRetry}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : proximos.length === 0 ? (
        <div className="flex items-start gap-2">
          <PartyPopper size={16} aria-hidden="true" className="mt-2.5 text-fg-3" />
          <ModuleNote title={t("events.upcoming.empty")} hint={t("events.upcoming.emptyHint")} />
        </div>
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {proximos.map((e) => {
            const dia = zoneDate(Date.parse(e.starts_at), p.tz);
            const cupos = seatsLabel(e);
            const inscrito = Boolean(e.event_id && p.registered.has(e.event_id));
            return (
              <li key={e.event_id}>
                <button
                  type="button"
                  onClick={() => e.event_id && p.onOpen(e.event_id)}
                  className="flex w-full items-start gap-2 rounded-inner py-1.5 text-left transition-[background-color,transform] duration-(--dur-fast) ease-spazia hover:bg-hover motion-safe:active:scale-[0.99]"
                >
                  {/* La fecha completa la lee el texto oculto de la fila; la ficha visible dice día, número y mes. */}
                  <span
                    aria-hidden="true"
                    data-testid="event-date"
                    className={cn(
                      "flex shrink-0 flex-col items-center rounded-inner bg-sunken py-0.5 leading-tight",
                      prefersLongDate() ? "w-18" : "w-11",
                    )}
                  >
                    <span className="text-xs text-fg-2">{formatDay(dia, "weekday")}</span>
                    <span className="num text-base font-semibold text-fg">{formatDay(dia, "number")}</span>
                    <span className="text-xs text-fg-2">{monthShort(dia)}</span>
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-medium text-fg">{e.title}</span>
                    <span className="num block text-xs text-fg-2">
                      <span className="sr-only">{`${formatDay(dia, "long")}, `}</span>
                      {rangeLabel(Date.parse(e.starts_at), Date.parse(e.ends_at), p.tz, p.hour12)}
                    </span>
                    <span className="mt-0.5 flex flex-wrap gap-1">
                      {inscrito ? <Tag tone="accent">{t("events.state.registered")}</Tag> : null}
                      <Tag tone={isFull(e) ? "warn" : "nodata"}>{t(cupos.key, cupos.params)}</Tag>
                    </span>
                  </span>
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </Module>
  );
}
