// Piezas comunes del tablero: prioridad, vencimiento, responsable y «Ver más» (FE-15, FE-96).
import { CalendarDays, TriangleAlert } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { NativeSelect } from "../spaces/NativeSelect";
import { formatDay } from "../tasks/format";
import type { Priority } from "./api";
import type { Person } from "./hooks";
import { PRIORITY } from "./model";

export function PriorityBadge({ priority }: { priority: Priority }) {
  return (
    <Badge tone={PRIORITY[priority].tone}>
      <span className="sr-only">{t("board.priority.label")} </span>
      {t(PRIORITY[priority].key)}
    </Badge>
  );
}

export function DueDate({ day, overdue }: { day: string; overdue: boolean }) {
  const Icon = overdue ? TriangleAlert : CalendarDays;
  return (
    <span className={cn("num inline-flex items-center gap-1", overdue && "font-medium text-fg")}>
      <Icon size={12} aria-hidden="true" className={cn(overdue && "text-critical")} />
      {t(overdue ? "board.overdue" : "board.due", { date: formatDay(day) })}
    </span>
  );
}

export function AssigneeSelect({
  id,
  value,
  people,
  meId,
  disabled,
  onChange,
}: {
  id: string;
  value: string;
  people: readonly Person[];
  meId: string;
  disabled?: boolean;
  onChange: (value: string) => void;
}) {
  return (
    <NativeSelect id={id} value={value} disabled={disabled} onChange={(e) => onChange(e.target.value)}>
      <option value="">{t("board.unassigned")}</option>
      {people.map((p) => (
        <option key={p.id} value={p.id}>
          {p.id === meId ? t("board.detail.you", { name: p.name }) : p.name}
        </option>
      ))}
    </NativeSelect>
  );
}

export function MoreButton({ more, busy, onClick }: { more: boolean; busy: boolean; onClick: () => void }) {
  return more ? (
    <Button variant="outline" className="self-center" disabled={busy} onClick={onClick}>
      {t("board.more")}
    </Button>
  ) : null;
}
