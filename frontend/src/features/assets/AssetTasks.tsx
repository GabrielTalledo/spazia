// Tareas enlazadas a un activo, en el orden del servidor (la creada más recientemente primero) y con su fecha de cierre
// (FE-26, SPEC-030 R3).
import { Link } from "react-router";
import type { Key } from "../../i18n";
import { t } from "../../i18n";
import { Tag } from "../bookings/parts";
import type { Tone } from "../bookings/model";
import type { AssetDetail } from "./api";
import { formatMoment } from "./model";

type Task = AssetDetail["work_items"][number];

const STATE: Record<Task["status"], { key: Key; tone: Tone }> = {
  todo: { key: "assets.task.todo", tone: "nodata" },
  in_progress: { key: "assets.task.inProgress", tone: "accent" },
  done: { key: "assets.task.done", tone: "ok" },
};

export function AssetTasks({ tasks, spaceSlug }: { tasks: readonly Task[]; spaceSlug: string }) {
  const board = `/ops/board?space=${encodeURIComponent(spaceSlug)}`;
  return (
    <section aria-labelledby="asset-tasks" className="grid gap-2 border-t border-border pt-3">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h3 id="asset-tasks" className="text-sm font-semibold text-fg">
          {t("assets.sheet.tasks")}
        </h3>
        {tasks.length > 0 ? (
          <span className="num text-xs text-fg-2">{t("assets.sheet.tasksCount", { n: tasks.length })}</span>
        ) : null}
      </div>
      {tasks.length === 0 ? (
        <p className="text-sm text-fg-2">{t("assets.sheet.noTasks")}</p>
      ) : (
        <ul className="grid divide-y divide-border rounded-card border border-border bg-surface">
          {tasks.map((task) => (
            <li key={task.work_item_id} className="flex flex-wrap items-center justify-between gap-2 p-2.5">
              <div className="grid min-w-0 flex-1 basis-48 gap-0.5">
                <Link
                  to={`${board}&task=${encodeURIComponent(task.work_item_id)}`}
                  className="min-h-6 text-sm break-words text-fg underline underline-offset-2"
                >
                  {task.title}
                </Link>
                <span className="num text-xs text-fg-2">
                  {task.closed_at
                    ? t("assets.sheet.closed", { date: formatMoment(task.closed_at) })
                    : t("assets.sheet.open")}
                </span>
              </div>
              <Tag tone={STATE[task.status].tone}>{t(STATE[task.status].key)}</Tag>
            </li>
          ))}
        </ul>
      )}
      <Link to={board} className="inline-flex min-h-6 items-center justify-self-start text-sm text-accent underline">
        {t("assets.sheet.board")}
      </Link>
    </section>
  );
}
