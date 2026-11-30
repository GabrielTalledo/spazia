// «Mis reportes»: quien reporta ve solo lo suyo y su estado (FE-20, SPEC-029 R8).
import { MessageSquareWarning, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t } from "../../i18n";
import { usePrefs } from "../../theme/usePrefs";
import { MoreButton } from "../board/parts";
import { usePages } from "../comms/pages";
import { Box, Rows } from "../comms/parts";
import { formatLima } from "../tasks/format";
import type { Incident } from "./api";
import { IncidentBadge } from "./IncidentBadge";
import { CATEGORY_KEY } from "./model";

export function MyIncidents({ spaceName }: { spaceName: (id: string) => string | undefined }) {
  const pages = usePages<Incident>(["incidents", "mine"], "/api/v1/me/incidents");
  const hour12 = usePrefs().hourFormat === "12h";
  return (
    <Box title={t("incident.mine.title")}>
      {pages.isPending ? (
        <Rows />
      ) : pages.isError ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("incident.error")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void pages.refetch()}>{t("state.retry")}</Button>}
        />
      ) : pages.items.length === 0 ? (
        <EmptyState
          icon={MessageSquareWarning}
          title={t("incident.mine.empty.title")}
          hint={t("incident.mine.empty.hint")}
        />
      ) : (
        <ul className="flex flex-col">
          {pages.items.map((i) => (
            <li
              key={i.incident_id}
              className="motion-fade flex flex-col gap-0.5 border-b border-border py-2 last:border-b-0 starting:opacity-0"
            >
              <div className="grid grid-cols-[6.5rem_minmax(0,1fr)_auto] items-center gap-x-2">
                <span className="justify-self-start">
                  <IncidentBadge status={i.status} />
                </span>
                <span className="flex min-w-0 items-baseline gap-2">
                  <span className="truncate text-sm font-medium text-fg">{t(CATEGORY_KEY[i.category])}</span>
                  <span className="truncate text-xs text-fg-2">{spaceName(i.space_id)}</span>
                </span>
                <time dateTime={i.created_at} className="num text-xs text-fg-2">
                  {formatLima(i.created_at, hour12)}
                </time>
              </div>
              <p className="text-sm break-words text-fg">{i.description}</p>
              {i.resolution_note ? (
                <p className="text-sm break-words text-fg-2">{t("incident.mine.note", { note: i.resolution_note })}</p>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      <MoreButton more={pages.hasNextPage} busy={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()} />
    </Box>
  );
}
