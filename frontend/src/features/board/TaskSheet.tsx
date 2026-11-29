// Ficha de una tarea: datos editables, origen enlazado y pestañas de lista, comentarios e historial (FE-15, FE-19,
// FE-21, DLT-019). Base: `JobDetail` del prototipo dentro de su hoja lateral.
import { BellRing, MessageSquareWarning, SearchX } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { Badge } from "../../components/ui/Badge";
import { EmptyState } from "../../components/ui/EmptyState";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { Skeleton } from "../../components/ui/Skeleton";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/Tabs";
import { t } from "../../i18n";
import { Notice } from "../bookings/parts";
import { CATEGORY_KEY } from "../incidents/model";
import type { WorkItem, WorkItemDetail } from "./api";
import { useItem, useSaveItem, type Person } from "./hooks";
import { ORIGIN_KEY, pendingChecks, problemMessage, statusOf, type Message } from "./model";
import { TaskChecks } from "./TaskChecks";
import { TaskFields } from "./TaskFields";
import { assetProblem } from "./AssetField";
import { TaskComments, TaskTimeline } from "./TaskLogs";

interface Props {
  spaceId: string;
  spaceSlug: string;
  itemId: string;
  seen: readonly (Person | null)[];
  onClose: () => void;
}

export function TaskSheet({ onClose, ...props }: Props) {
  const query = useItem(props.spaceId, props.itemId);
  const item = query.data;
  return (
    <Sheet open onOpenChange={(o) => !o && onClose()}>
      <SheetContent className="w-[min(96vw,34rem)]">
        <SheetHeader>
          <SheetTitle className="break-words">{item?.title ?? t("board.detail.title")}</SheetTitle>
          <SheetDescription>{t("board.detail.description")}</SheetDescription>
        </SheetHeader>
        {item ? (
          <Body {...props} item={item} />
        ) : query.isError ? (
          <div className="p-(--pad-card)">
            <EmptyState icon={SearchX} title={t("board.detail.missing")} hint={t("board.problem.missing")} />
          </div>
        ) : (
          <div aria-hidden="true" className="grid gap-2 p-(--pad-card)">
            <Skeleton className="h-8" />
            <Skeleton className="h-24" />
            <Skeleton className="h-40" />
          </div>
        )}
      </SheetContent>
    </Sheet>
  );
}

function useChange(spaceId: string, itemId: string, item: WorkItemDetail) {
  const save = useSaveItem(spaceId, itemId);
  const [notice, setNotice] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const change = (changes: Partial<WorkItem>) => {
    setNotice(null);
    save.mutate(
      { title: item.title, status: item.status, priority: item.priority, ...changes },
      {
        onSuccess: () => setNotice({ kind: "ok", message: { key: "board.detail.saved" } }),
        onError: (e) =>
          setNotice({
            kind: "error",
            message:
              assetProblem(e) ??
              (statusOf(e) === 422 && changes.assignee_id
                ? { key: "board.problem.assignee" }
                : problemMessage(e, { toDone: changes.status === "done", pending: pendingChecks(item) })),
          }),
      },
    );
  };
  return { change, notice, busy: save.isPending };
}

function Body({ spaceId, spaceSlug, itemId, item, seen }: Omit<Props, "onClose"> & { item: WorkItemDetail }) {
  const { change, notice, busy } = useChange(spaceId, itemId, item);
  return (
    <div className="flex min-h-0 flex-col gap-3 overflow-y-auto p-(--pad-card)">
      <TaskFields item={item} spaceId={spaceId} seen={seen} busy={busy} onChange={change} />
      {notice ? <Notice kind={notice.kind} message={notice.message} /> : null}
      <p className="text-sm break-words whitespace-pre-line text-fg">
        {item.description || t("board.detail.noDescription")}
      </p>
      <Origins item={item} spaceSlug={spaceSlug} />
      <Tabs defaultValue="checks">
        <TabsList variant="line" aria-label={t("board.tabs.label")}>
          <TabsTrigger value="checks">{t("board.tabs.checks")}</TabsTrigger>
          <TabsTrigger value="comments">{t("board.tabs.comments")}</TabsTrigger>
          <TabsTrigger value="history">{t("board.tabs.history")}</TabsTrigger>
        </TabsList>
        <TabsContent value="checks">
          <TaskChecks spaceId={spaceId} itemId={itemId} locked={item.status === "done"} />
        </TabsContent>
        <TabsContent value="comments">
          <TaskComments spaceId={spaceId} itemId={itemId} />
        </TabsContent>
        <TabsContent value="history">
          <TaskTimeline spaceId={spaceId} itemId={itemId} />
        </TabsContent>
      </Tabs>
    </div>
  );
}

const LINK = "inline-flex min-h-6 items-center gap-1 text-accent underline underline-offset-2";

function Origins({ item, spaceSlug }: { item: WorkItemDetail; spaceSlug: string }) {
  const space = `space=${encodeURIComponent(spaceSlug)}`;
  return (
    <div className="flex flex-wrap items-center gap-2 text-sm">
      {item.origin ? (
        <Badge tone="outline" dot={false}>
          {t(ORIGIN_KEY[item.origin])}
        </Badge>
      ) : null}
      {item.alert ? (
        <Link to={`/ops/alerts?${space}&alert=${encodeURIComponent(item.alert.alert_id)}`} className={LINK}>
          <BellRing size={14} aria-hidden="true" />
          {t("board.detail.alert", { title: item.alert.title })}
        </Link>
      ) : null}
      {item.incident ? (
        <Link to={`/ops/incidents?${space}&incident=${encodeURIComponent(item.incident.incident_id)}`} className={LINK}>
          <MessageSquareWarning size={14} aria-hidden="true" />
          {t("board.detail.incident", { category: t(CATEGORY_KEY[item.incident.category]) })}
        </Link>
      ) : null}
      {item.escalated_at ? (
        <Badge tone="critical">{t("board.detail.escalated")}</Badge>
      ) : item.reminded_at ? (
        <Badge tone="warn">{t("board.detail.reminded")}</Badge>
      ) : null}
    </div>
  );
}
