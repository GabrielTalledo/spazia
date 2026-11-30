// Tabla densa de tareas programadas (FE-118): tipo, dónde, programación, próxima y última ejecución, activación con
// interruptor y acciones de historial y edición. En pantallas angostas la tabla se desplaza dentro de su marco.
import { History, Pencil } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { usePrefs } from "../../theme/usePrefs";
import { Switch } from "../notifications/parts";
import type { ScheduledTask } from "./api";
import { formatLima } from "./format";
import { KIND_LABEL, describeSchedule } from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";

export function TaskTable({
  tasks,
  nameOf,
  selected,
  busy,
  canEdit,
  onToggle,
  onEdit,
  onHistory,
}: {
  tasks: ScheduledTask[];
  nameOf: (spaceId: string | null | undefined) => string;
  selected: string | null;
  busy: boolean;
  canEdit: (task: ScheduledTask) => boolean;
  onToggle: (task: ScheduledTask, enabled: boolean) => void;
  onEdit: (task: ScheduledTask) => void;
  onHistory: (task: ScheduledTask) => void;
}) {
  const hour12 = usePrefs().hourFormat === "12h";
  return (
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("tasks.list")}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{t("tasks.list")}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {(["name", "kind", "scope", "when", "next", "last", "active"] as const).map((c) => (
              <th key={c} scope="col" className={TH}>
                {t(`tasks.col.${c}`)}
              </th>
            ))}
            <th scope="col" className={TH}>
              <span className="sr-only">{t("tasks.col.actions")}</span>
            </th>
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {tasks.map((task) => {
            const name = task.title ?? t(KIND_LABEL[task.kind]);
            const id = task.scheduled_task_id ?? "";
            return (
              <tr
                key={id}
                aria-selected={selected === id}
                className={cn(
                  "h-9 transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none",
                  selected === id && "bg-accent-soft",
                )}
              >
                <th scope="row" className={cn(TD, "text-left font-medium")}>
                  {name}
                </th>
                <td className={TD}>{t(KIND_LABEL[task.kind])}</td>
                <td className={TD}>{task.scope === "global" ? t("tasks.platform") : nameOf(task.space_id)}</td>
                <td className={cn(TD, "text-fg-2")}>{describeSchedule(task)}</td>
                <td className={cn(TD, "num")}>
                  {task.enabled && task.next_run_at ? (
                    formatLima(task.next_run_at, hour12)
                  ) : (
                    <Badge tone="nodata">{t(task.enabled ? "tasks.noNext" : "tasks.paused")}</Badge>
                  )}
                </td>
                <td className={cn(TD, "num text-fg-2")}>
                  {task.last_run_at ? formatLima(task.last_run_at, hour12) : t("tasks.never")}
                </td>
                <td className={TD}>
                  <Switch
                    checked={task.enabled}
                    onChange={(v) => onToggle(task, v)}
                    label={t("tasks.toggle", { name })}
                    disabled={busy || !canEdit(task)}
                  />
                </td>
                <td className={TD}>
                  <div className="flex gap-1">
                    <Button
                      variant="ghost"
                      size="icon"
                      aria-label={t("tasks.history", { name })}
                      aria-pressed={selected === id}
                      onClick={() => onHistory(task)}
                    >
                      <History size={14} aria-hidden="true" />
                    </Button>
                    {canEdit(task) ? (
                      <Button
                        variant="ghost"
                        size="icon"
                        aria-label={t("tasks.edit", { name })}
                        onClick={() => onEdit(task)}
                      >
                        <Pencil size={14} aria-hidden="true" />
                      </Button>
                    ) : null}
                  </div>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
