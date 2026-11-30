// Lo que aún espera atención, con lo más antiguo primero y su tarea del tablero si la tiene (FE-20, FE-21).
import { ChevronRight } from "lucide-react";
import { useState } from "react";
import { t } from "../../i18n";
import { STATUS_KEY } from "../board/model";
import { Box } from "../comms/parts";
import type { Incident } from "./api";
import { IncidentBadge } from "./IncidentBadge";
import { CATEGORY_KEY } from "./model";
import { ageInDays, pendingOldestFirst, recentlyClosed } from "./summary";

function ageText(days: number) {
  if (days === 0) return t("incident.pending.today");
  return t(days === 1 ? "incident.pending.dayAgo" : "incident.pending.daysAgo", { count: days });
}

function taskText(task: Incident["work_item"]) {
  if (!task) return t("incident.pending.noTask");
  return t("incident.pending.task", { title: task.title, status: t(STATUS_KEY[task.status]) });
}

export function PendingList({
  items,
  more,
  onOpen,
}: {
  items: Incident[];
  more: boolean;
  onOpen: (incidentId: string) => void;
}) {
  const [now] = useState(() => Date.now());
  const pending = pendingOldestFirst(items);
  return (
    <Box
      title={t("incident.pending.title")}
      aside={
        <span className="num text-xs text-fg-2">{t(more ? "incident.pending.partial" : "incident.pending.order")}</span>
      }
    >
      {pending.length === 0 ? (
        <p className="text-sm text-fg-2">{t("incident.pending.none")}</p>
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {pending.map((i) => (
            <li key={i.incident_id}>
              <button
                type="button"
                onClick={() => onOpen(i.incident_id)}
                className="group flex w-full min-w-0 items-center gap-2 rounded-control px-1.5 py-1.5 text-left transition-colors duration-(--dur-fast) outline-none hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring)"
              >
                <span className="grid min-w-0 flex-1 grid-cols-[6.5rem_minmax(0,1fr)_auto] items-center gap-x-2 gap-y-0.5">
                  <span className="justify-self-start">
                    <IncidentBadge status={i.status} />
                  </span>
                  <span className="truncate text-sm font-medium text-fg">{t(CATEGORY_KEY[i.category])}</span>
                  <span className="num text-xs text-fg-2">{ageText(ageInDays(i.created_at, now))}</span>
                  <span className="col-span-full truncate text-xs text-fg-2">{taskText(i.work_item)}</span>
                </span>
                <ChevronRight
                  size={14}
                  aria-hidden="true"
                  className="shrink-0 text-fg-3 transition-transform duration-(--dur-fast) group-hover:translate-x-0.5 motion-reduce:transition-none"
                />
              </button>
            </li>
          ))}
        </ul>
      )}
    </Box>
  );
}

export function ClosedList({ items, onOpen }: { items: Incident[]; onOpen: (incidentId: string) => void }) {
  const [now] = useState(() => Date.now());
  const closed = recentlyClosed(items, 3);
  if (!closed.length) return null;
  return (
    <Box title={t("incident.closed.title")}>
      <ul className="flex flex-col divide-y divide-border">
        {closed.map((i) => (
          <li key={i.incident_id}>
            <button
              type="button"
              onClick={() => onOpen(i.incident_id)}
              className="grid w-full min-w-0 grid-cols-[6.5rem_minmax(0,1fr)_auto] items-center gap-x-2 gap-y-0.5 rounded-control px-1.5 py-1.5 text-left transition-colors duration-(--dur-fast) outline-none hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring)"
            >
              <span className="justify-self-start">
                <IncidentBadge status={i.status} />
              </span>
              <span className="truncate text-sm font-medium text-fg">{t(CATEGORY_KEY[i.category])}</span>
              <span className="num text-xs text-fg-2">{ageText(ageInDays(i.updated_at ?? i.created_at, now))}</span>
              <span className="col-span-full truncate text-xs text-fg-2">
                {i.resolution_note ?? t("incident.closed.noNote")}
              </span>
            </button>
          </li>
        ))}
      </ul>
    </Box>
  );
}
