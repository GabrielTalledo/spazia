// Tarjeta del tablero: abre la ficha, muestra prioridad, fecha, responsable, avance y origen; se arrastra, se mueve
// con Alt y las flechas o desde su menú (FE-15, WCAG 2.1.1 y 2.5.7).
import { ArrowRight, BellRing, ListChecks, MessageSquareWarning, Repeat } from "lucide-react";
import type { KeyboardEvent } from "react";
import { Button } from "../../components/ui/Button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "../../components/ui/DropdownMenu";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Avatar } from "../identity/Avatar";
import type { Origin, WorkStatus } from "./api";
import { isOverdue, neighbour, ORIGIN_KEY, STATUS_KEY, STATUSES, type BoardItem } from "./model";
import { DueDate, PriorityBadge } from "./parts";

const ORIGIN_ICON: Partial<Record<Origin, typeof BellRing>> = {
  alert: BellRing,
  incident: MessageSquareWarning,
  maintenance_plan: Repeat,
};

export function TaskCard({
  item,
  spaceName,
  now,
  selected,
  onOpen,
  onMove,
}: {
  item: BoardItem;
  /** Solo en la vista de varios espacios. */
  spaceName?: string;
  now: number;
  selected: boolean;
  onOpen: () => void;
  onMove: (status: WorkStatus) => void;
}) {
  const keys = (e: KeyboardEvent) => {
    if (!e.altKey || (e.key !== "ArrowLeft" && e.key !== "ArrowRight")) return;
    e.preventDefault();
    const to = neighbour(item.status, e.key === "ArrowRight" ? 1 : -1);
    if (to) onMove(to);
  };
  return (
    <li
      draggable
      onDragStart={(e) => {
        e.dataTransfer.setData("text/plain", item.work_item_id);
        e.dataTransfer.effectAllowed = "move";
      }}
      className={cn(
        "motion-fade flex cursor-grab flex-col gap-1 rounded-control border border-border bg-surface p-2 shadow-card hover:border-border-strong active:cursor-grabbing starting:translate-y-1 starting:opacity-0",
        selected && "border-accent bg-accent-soft",
      )}
    >
      <div className="flex items-start gap-1">
        <button
          type="button"
          data-card={item.work_item_id}
          aria-label={t("board.card.open", { title: item.title })}
          aria-keyshortcuts="Alt+ArrowLeft Alt+ArrowRight"
          onClick={onOpen}
          onKeyDown={keys}
          className="min-h-6 min-w-0 flex-1 rounded-control text-left text-sm font-medium break-words text-fg hover:underline focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none"
        >
          {item.title}
        </button>
        <MoveMenu item={item} onMove={onMove} />
      </div>
      <Facts item={item} now={now} />
      <div className="flex items-center gap-1.5 text-xs text-fg-2">
        {item.assignee ? <Avatar id={item.assignee.app_user_id} name={item.assignee.display_name} size="sm" /> : null}
        <span className="min-w-0 truncate">{item.assignee?.display_name ?? t("board.unassigned")}</span>
        {spaceName ? <span className="ml-auto min-w-0 truncate">{spaceName}</span> : null}
      </div>
    </li>
  );
}

function MoveMenu({ item, onMove }: { item: BoardItem; onMove: (status: WorkStatus) => void }) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button variant="ghost" size="icon" aria-label={t("board.card.move", { title: item.title })}>
          <ArrowRight size={14} aria-hidden="true" />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end">
        {STATUSES.filter((s) => s !== item.status).map((s) => (
          <DropdownMenuItem key={s} onSelect={() => onMove(s)}>
            {t("board.card.moveTo", { status: t(STATUS_KEY[s]) })}
          </DropdownMenuItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

function Facts({ item, now }: { item: BoardItem; now: number }) {
  const OriginIcon = item.origin ? ORIGIN_ICON[item.origin] : undefined;
  return (
    <div className="flex flex-wrap items-center gap-x-2 gap-y-1 text-xs text-fg-2">
      <PriorityBadge priority={item.priority} />
      {item.due_on ? <DueDate day={item.due_on} overdue={isOverdue(item, now)} /> : null}
      {item.checks_total > 0 ? (
        <span className="num inline-flex items-center gap-1">
          <ListChecks size={12} aria-hidden="true" />
          {t("board.checks", { done: item.checks_done, total: item.checks_total })}
        </span>
      ) : null}
      {OriginIcon && item.origin ? (
        <span className="inline-flex items-center gap-1">
          <OriginIcon size={12} aria-hidden="true" />
          {t(ORIGIN_KEY[item.origin])}
        </span>
      ) : null}
    </div>
  );
}
