// Detalle de una incidencia para el equipo: quién reportó, tarea enlazada y atención (FE-20, FE-21).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { KanbanSquare, SearchX, X } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { usePrefs } from "../../theme/usePrefs";
import { problemMessage, STATUS_KEY, type Message } from "../board/model";
import { Notice } from "../bookings/parts";
import { Box } from "../comms/parts";
import { formatLima } from "../tasks/format";
import { createFromIncident, getIncident, type Incident } from "./api";
import { Attend } from "./Attend";
import { IncidentBadge } from "./IncidentBadge";
import { CATEGORY_KEY, nextStatuses } from "./model";

export type Feedback = { kind: "ok" | "error"; message: Message } | null;

interface Props {
  spaceId: string;
  spaceSlug: string;
  incidentId: string;
  onClose: () => void;
}

export function IncidentDetail({ spaceId, spaceSlug, incidentId, onClose }: Props) {
  const query = useQuery({
    queryKey: ["incidents", "one", spaceId, incidentId],
    queryFn: ({ signal }) => getIncident(spaceId, incidentId, { signal }),
    retry: false,
  });
  const [notice, setNotice] = useState<Feedback>(null);
  const close = (
    <Button variant="ghost" size="icon" aria-label={t("incident.detail.close")} onClick={onClose}>
      <X size={16} aria-hidden="true" />
    </Button>
  );
  const incident = query.data;
  if (!incident) {
    return query.isError ? (
      <EmptyState
        icon={SearchX}
        title={t("incident.detail.missing")}
        hint={t("board.problem.missing")}
        action={close}
      />
    ) : (
      <Skeleton className="h-64" />
    );
  }
  const open = nextStatuses(incident.status).length > 0;
  return (
    <Box title={t("incident.detail.title")} aside={close}>
      <Facts incident={incident} spaceSlug={spaceSlug} />
      {notice ? <Notice kind={notice.kind} message={notice.message} /> : null}
      {open && (!incident.work_item || incident.work_item.status === "done") ? (
        <CreateTask spaceId={spaceId} incidentId={incidentId} onResult={setNotice} />
      ) : null}
      {open ? (
        <Attend key={incident.status} spaceId={spaceId} incident={incident} onResult={setNotice} />
      ) : (
        <p className="text-sm text-fg-2">{t("incident.detail.final")}</p>
      )}
    </Box>
  );
}

function Facts({ incident, spaceSlug }: { incident: Incident; spaceSlug: string }) {
  const task = incident.work_item;
  const hour12 = usePrefs().hourFormat === "12h";
  return (
    <>
      <div className="flex flex-wrap items-center gap-2">
        <IncidentBadge status={incident.status} />
        <span className="text-sm font-medium text-fg">{t(CATEGORY_KEY[incident.category])}</span>
      </div>
      <p className="text-sm break-words whitespace-pre-line text-fg">{incident.description}</p>
      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-1 text-sm">
        {incident.reporter ? (
          <>
            <dt className="text-fg-2">{t("incident.detail.reporter")}</dt>
            <dd className="text-fg">{incident.reporter.display_name}</dd>
          </>
        ) : null}
        <dt className="text-fg-2">{t("incident.detail.when")}</dt>
        <dd className="num text-fg">{formatLima(incident.created_at, hour12)}</dd>
        {task ? (
          <>
            <dt className="text-fg-2">{t("incident.detail.task")}</dt>
            <dd className="flex flex-wrap items-center gap-2">
              <Link
                to={`/ops/board?space=${encodeURIComponent(spaceSlug)}&task=${encodeURIComponent(task.work_item_id)}`}
                aria-label={t("incident.detail.openTask", { title: task.title })}
                className="inline-flex min-h-6 items-center text-accent underline underline-offset-2"
              >
                {task.title}
              </Link>
              <span className="text-xs text-fg-2">{t(STATUS_KEY[task.status])}</span>
            </dd>
          </>
        ) : null}
      </dl>
    </>
  );
}

function CreateTask({
  spaceId,
  incidentId,
  onResult,
}: {
  spaceId: string;
  incidentId: string;
  onResult: (r: Feedback) => void;
}) {
  const qc = useQueryClient();
  const task = useMutation({
    mutationFn: () => createFromIncident(spaceId, incidentId, {}),
    onMutate: () => onResult(null),
    onSuccess: () => onResult({ kind: "ok", message: { key: "incident.detail.taskCreated" } }),
    onError: (e) => onResult({ kind: "error", message: problemMessage(e) }),
    onSettled: () => {
      void qc.invalidateQueries({ queryKey: ["incidents"] });
      void qc.invalidateQueries({ queryKey: ["board"] });
    },
  });
  return (
    <Button variant="outline" className="self-start" disabled={task.isPending} onClick={() => task.mutate()}>
      <KanbanSquare size={16} aria-hidden="true" />
      {t("incident.detail.createTask")}
    </Button>
  );
}
