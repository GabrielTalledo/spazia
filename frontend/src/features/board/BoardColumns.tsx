// Las tres columnas del tablero con zona de destino para arrastrar (FE-15). Base: `JobsBoard` del prototipo.
import { useState } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { WorkStatus } from "./api";
import { sortItems, STATUS_KEY, STATUSES, type BoardItem } from "./model";
import { TaskCard } from "./TaskCard";

interface Props {
  items: readonly BoardItem[];
  spaceName?: (spaceId: string) => string | undefined;
  now: number;
  selectedId: string | null;
  onOpen: (item: BoardItem) => void;
  onMove: (item: BoardItem, status: WorkStatus) => void;
}

export function BoardColumns(props: Props) {
  return (
    <div className="grid flex-1 gap-(--gap) md:grid-cols-3">
      {STATUSES.map((status) => (
        <Column key={status} status={status} {...props} />
      ))}
    </div>
  );
}

function Column({ status, items, spaceName, now, selectedId, onOpen, onMove }: Props & { status: WorkStatus }) {
  const [over, setOver] = useState(false);
  const column = sortItems(items.filter((i) => i.status === status));
  return (
    <section
      aria-labelledby={`col-${status}`}
      onDragOver={(e) => {
        e.preventDefault();
        setOver(true);
      }}
      onDragLeave={(e) => {
        if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setOver(false);
      }}
      onDrop={(e) => {
        e.preventDefault();
        setOver(false);
        const dragged = items.find((i) => i.work_item_id === e.dataTransfer.getData("text/plain"));
        if (dragged && dragged.status !== status) onMove(dragged, status);
      }}
      className={cn(
        "flex min-w-0 flex-col gap-1.5 rounded-card border border-border bg-sunken p-2",
        over && "border-accent bg-accent-soft",
      )}
    >
      <h2 id={`col-${status}`} className="flex items-baseline justify-between gap-2 text-sm font-semibold text-fg">
        {t(STATUS_KEY[status])}
        <span className="num text-xs font-normal text-fg-2">{column.length}</span>
      </h2>
      <ul className="flex flex-col gap-1.5">
        {column.map((i) => (
          <TaskCard
            key={i.work_item_id}
            item={i}
            spaceName={spaceName?.(i.spaceId)}
            now={now}
            selected={i.work_item_id === selectedId}
            onOpen={() => onOpen(i)}
            onMove={(to) => onMove(i, to)}
          />
        ))}
      </ul>
      {column.length === 0 || over ? (
        <p className="rounded-control border border-dashed border-border-strong p-2 text-center text-xs text-fg-2">
          {t(over ? "board.column.drop" : "board.column.empty")}
        </p>
      ) : null}
    </section>
  );
}
