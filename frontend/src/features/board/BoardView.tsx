// Vista `/ops/board` del operador y administrador: filtros en la dirección, tres columnas, ficha lateral y alta de
// tareas (FE-15, FE-18, FE-21, DLT-017). Base: `JobsBoard` del prototipo (barra, hoja por parámetro y alta).
import { KanbanSquare, Plus, SearchX, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { boardMessages } from "../../i18n/es/board";
import { useNow } from "../../routes/panel/hooks/useNow";
import { Notice } from "../bookings/parts";
import type { BoardFilters, WorkStatus } from "./api";
import { BoardColumns } from "./BoardColumns";
import { BoardFilterBar, type SetParams } from "./BoardFilterBar";
import { useBoard, useMove } from "./hooks";
import { ORIGINS, pendingChecks, PRIORITIES, problemMessage, STATUS_KEY, type BoardItem, type Message } from "./model";
import { TaskForm } from "./TaskForm";
import { TaskSheet } from "./TaskSheet";

registerMessages(boardMessages);

type Feedback = { kind: "ok" | "error"; message: Message } | null;

const personOf = (i: BoardItem) => (i.assignee ? { id: i.assignee.app_user_id, name: i.assignee.display_name } : null);

/** Movimiento con aviso hablado y foco devuelto a la tarjeta en su columna nueva. */
function useAnnouncedMove(filters: BoardFilters, setNotice: (n: Feedback) => void) {
  const move = useMove(filters);
  return (item: BoardItem, to: WorkStatus) => {
    setNotice(null);
    const params = { title: item.title, status: t(STATUS_KEY[to]) };
    move.mutate(
      { item, status: to },
      {
        onSuccess: () => {
          setNotice({ kind: "ok", message: { key: "board.moved", params } });
          setTimeout(() => document.querySelector<HTMLElement>(`[data-card="${item.work_item_id}"]`)?.focus());
        },
        onError: (e) =>
          setNotice({
            kind: "error",
            message: problemMessage(e, { toDone: to === "done", pending: pendingChecks(item) }),
          }),
      },
    );
  };
}

function useBoardParams() {
  const [params, setParams] = useSearchParams();
  const set: SetParams = (changes) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p);
        for (const [k, v] of Object.entries(changes)) {
          if (v === null) next.delete(k);
          else next.set(k, v);
        }
        return next;
      },
      { replace: true },
    );
  const filters: BoardFilters = {
    priority: PRIORITIES.find((p) => p === params.get("priority")),
    origin: ORIGINS.find((o) => o === params.get("origin")),
    mine: params.get("mine") === "1",
  };
  return { params, set, filters };
}

export default function BoardView() {
  const { espacios, status } = useSpaces();
  const { params, set, filters } = useBoardParams();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM));
  const shown = space ? [space] : espacios;
  const board = useBoard(
    shown.map((e) => e.space_id),
    filters,
  );
  const now = useNow();
  const [creating, setCreating] = useState(false);
  const [notice, setNotice] = useState<Feedback>(null);
  const onMove = useAnnouncedMove(filters, setNotice);
  const filtered = Boolean(filters.priority || filters.origin || filters.mine);
  const loading = status === "pending" || (board.pending && board.items.length === 0);

  // `at` guarda el espacio de la ficha abierta cuando se ven todos a la vez.
  const taskId = params.get("task");
  const sheetSpace =
    espacios.find((e) => e.space_id === board.items.find((i) => i.work_item_id === taskId)?.spaceId) ??
    space ??
    espacios.find((e) => e.slug === params.get("at")) ??
    (espacios.length === 1 ? espacios[0] : undefined);

  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap) lg:min-h-full">
      <PageHeader
        title={t("board.title")}
        description={t("board.hint")}
        className="mb-0"
        actions={
          <Button disabled={espacios.length === 0} onClick={() => setCreating(true)}>
            <Plus size={16} aria-hidden="true" />
            {t("board.new")}
          </Button>
        }
      />
      <BoardFilterBar
        spaces={espacios}
        slug={space?.slug ?? ""}
        filters={filters}
        count={loading ? null : board.items.length}
        set={set}
      />
      {notice ? <Notice kind={notice.kind} message={notice.message} /> : null}
      {loading ? (
        <div aria-hidden="true" className="grid gap-(--gap) md:grid-cols-3">
          {[0, 1, 2].map((i) => (
            <Skeleton key={i} className="h-64" />
          ))}
        </div>
      ) : board.error || status === "error" ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("board.error.title")}
          hint={t("state.errorHint")}
          action={<Button onClick={board.refetch}>{t("state.retry")}</Button>}
        />
      ) : board.items.length === 0 && filtered ? (
        <EmptyState
          icon={SearchX}
          title={t("board.emptyFiltered.title")}
          hint={t("board.emptyFiltered.hint")}
          action={
            <Button variant="outline" onClick={() => set({ priority: null, origin: null, mine: null })}>
              {t("board.clear")}
            </Button>
          }
        />
      ) : (
        <>
          {board.items.length === 0 ? (
            <EmptyState icon={KanbanSquare} title={t("board.empty.title")} hint={t("board.empty.hint")} />
          ) : null}
          <BoardColumns
            items={board.items}
            spaceName={shown.length > 1 ? (id) => espacios.find((e) => e.space_id === id)?.name : undefined}
            now={now}
            selectedId={taskId}
            onOpen={(i) =>
              set({ task: i.work_item_id, at: espacios.find((e) => e.space_id === i.spaceId)?.slug ?? null })
            }
            onMove={onMove}
          />
        </>
      )}
      {taskId && sheetSpace ? (
        <TaskSheet
          key={taskId}
          spaceId={sheetSpace.space_id}
          spaceSlug={sheetSpace.slug}
          itemId={taskId}
          seen={board.items.filter((i) => i.spaceId === sheetSpace.space_id).map(personOf)}
          onClose={() => set({ task: null, at: null })}
        />
      ) : null}
      {creating ? (
        <TaskForm
          spaces={espacios}
          initialSpace={(space ?? espacios[0]).space_id}
          seen={board.items.map(personOf)}
          onClose={() => setCreating(false)}
          onCreated={() => {
            setCreating(false);
            setNotice({ kind: "ok", message: { key: "board.created" } });
          }}
        />
      ) : null}
    </section>
  );
}
