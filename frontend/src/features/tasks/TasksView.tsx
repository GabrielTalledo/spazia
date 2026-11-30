// Vista «Tareas programadas» (/ops/tasks, FE-118, DLT-017, DLT-036): el administrador ve todas o filtra por espacio; el operador
// trabaja en sus espacios. Alta, edición, pausa y reanudación, y el historial de ejecuciones con sus reintentos.
// Base: patrón de tablas con panel lateral de Avisos (notifications/RecipientRules); sin equivalente en el MVP, DLT-029.
import { CalendarClock, Plus, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { useMe } from "../../app/useSession";
import { ApiError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { ScheduledTask, TaskWrite } from "./api";
import { useSaveTask, useTasks } from "./hooks";
import { tasksMessages } from "./messages";
import { KIND_LABEL, OPERATOR_KINDS } from "./model";
import { RunHistory } from "./RunHistory";
import { TaskForm } from "./TaskForm";
import { TaskTable } from "./TaskTable";

registerMessages(tasksMessages);

type Aviso = { text: string; error?: boolean };

export default function TasksView() {
  const me = useMe();
  const admin = me.role === "admin";
  const role = admin ? "admin" : "operator";
  const [params, setParams] = useSearchParams();
  const { espacios, todos, status: estadoEspacios } = useSpaces();
  const elegido = espacios.find((e) => e.slug === params.get(SPACE_PARAM));
  const espacio = admin ? (elegido ?? null) : (elegido ?? espacios[0] ?? null);
  const nameOf = (id: string | null | undefined) => todos.find((e) => e.space_id === id)?.name ?? "—";
  const sinEspacios = !admin && estadoEspacios === "success" && espacios.length === 0;
  const lista = useTasks(admin, espacio?.space_id ?? "", estadoEspacios !== "pending" && !sinEspacios);
  const guardar = useSaveTask(admin);
  const [editando, setEditando] = useState<ScheduledTask | "nueva" | null>(null);
  const [historial, setHistorial] = useState<ScheduledTask | null>(null);
  const [aviso, setAviso] = useState<Aviso | null>(null);
  const tareas = lista.data?.pages.flatMap((p) => p.items) ?? [];
  const canEdit = (task: ScheduledTask) => admin || OPERATOR_KINDS.includes(task.kind);

  const elegirEspacio = (slug: string) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        if (slug) n.set(SPACE_PARAM, slug);
        else n.delete(SPACE_PARAM);
        return n;
      },
      { replace: true },
    );

  const motivo = (e: unknown): string =>
    e instanceof ApiError && e.status === 403
      ? t("tasks.err.denied")
      : e instanceof ApiError && e.status === 404
        ? t("tasks.err.gone")
        : t("tasks.err.save");

  const salvar = (task: ScheduledTask | null, body: TaskWrite, ok: string) =>
    guardar.mutate(
      { task, body },
      {
        onSuccess: () => {
          setEditando(null);
          setAviso({ text: ok });
        },
        onError: (e) => setAviso({ text: motivo(e), error: true }),
      },
    );

  const cuerpo = () => {
    if (lista.status === "pending" || estadoEspacios === "pending")
      return (
        <div aria-hidden="true" className="grid gap-1">
          {[0, 1, 2, 3].map((i) => (
            <Skeleton key={i} className="h-9" />
          ))}
        </div>
      );
    if (lista.status === "error") {
      const vetada = lista.error instanceof ApiError && lista.error.status === 403;
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t(vetada ? "tasks.forbidden" : "tasks.error")}
          hint={t(vetada ? "tasks.forbiddenHint" : "state.errorHint")}
          action={vetada ? undefined : <Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
        />
      );
    }
    if (tareas.length === 0)
      return <EmptyState icon={CalendarClock} title={t("tasks.empty")} hint={t("tasks.emptyHint")} />;
    return (
      <>
        <TaskTable
          tasks={tareas}
          nameOf={nameOf}
          selected={historial?.scheduled_task_id ?? null}
          busy={guardar.isPending}
          canEdit={canEdit}
          onToggle={(task, enabled) => salvar(task, { enabled }, t(enabled ? "tasks.resumedDone" : "tasks.pausedDone"))}
          onEdit={(task) => setEditando(task)}
          onHistory={(task) => setHistorial(historial?.scheduled_task_id === task.scheduled_task_id ? null : task)}
        />
        {lista.hasNextPage ? (
          <Button variant="outline" disabled={lista.isFetchingNextPage} onClick={() => void lista.fetchNextPage()}>
            {t("tasks.more")}
          </Button>
        ) : null}
      </>
    );
  };

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <h1 className="text-title font-semibold text-fg">{t("tasks.title")}</h1>
          <p className="text-sm text-fg-2">{t("tasks.hint")}</p>
        </div>
        {espacios.length > 0 && (admin || espacios.length > 1) ? (
          <label className="flex items-center gap-2 text-sm text-fg-2">
            {t("tasks.space.label")}
            <NativeSelect
              className="w-56"
              value={espacio?.slug ?? ""}
              onChange={(e) => {
                elegirEspacio(e.target.value);
                setHistorial(null);
              }}
            >
              {admin ? <option value="">{t("tasks.space.all")}</option> : null}
              {espacios.map((e) => (
                <option key={e.space_id} value={e.slug}>
                  {e.name}
                </option>
              ))}
            </NativeSelect>
          </label>
        ) : null}
        {sinEspacios ? null : (
          <Button onClick={() => setEditando("nueva")}>
            <Plus size={14} aria-hidden="true" />
            {t("tasks.add")}
          </Button>
        )}
      </header>
      {sinEspacios ? (
        <EmptyState icon={CalendarClock} title={t("tasks.space.none")} hint={t("tasks.space.noneHint")} />
      ) : (
        <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(340px,420px)]">
          <div className="grid min-w-0 gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-base font-semibold text-fg">{t("tasks.list")}</h2>
              {lista.status === "success" ? (
                <span className="num text-xs text-fg-3">{t("tasks.count", { n: tareas.length })}</span>
              ) : null}
            </div>
            <Toast text={aviso?.text ?? null} error={aviso?.error} />
            {cuerpo()}
          </div>
          {editando ? (
            <TaskForm
              key={editando === "nueva" ? "nueva" : editando.scheduled_task_id}
              task={editando === "nueva" ? null : editando}
              role={role}
              spaces={espacios}
              currentSpace={espacio?.space_id ?? ""}
              busy={guardar.isPending}
              onSave={(body) => salvar(editando === "nueva" ? null : editando, body, t("tasks.saved"))}
              onCancel={() => setEditando(null)}
            />
          ) : historial?.scheduled_task_id ? (
            <RunHistory
              key={historial.scheduled_task_id}
              taskId={historial.scheduled_task_id}
              name={historial.title ?? t(KIND_LABEL[historial.kind])}
              onClose={() => setHistorial(null)}
            />
          ) : null}
        </div>
      )}
    </section>
  );
}
