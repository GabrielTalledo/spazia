// Envíos de un boletín en línea de tiempo: fecha, estado, destinatarios y lectura (FE-31, FE-34).
// Base: `RunTimeline` de las tareas del MVP, sin pasos ni salidas técnicas.
import { Badge } from "../../components/ui/Badge";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { formatInstant } from "./model";
import { MoreButton } from "./MoreButton";
import { useIssues } from "./newsletterHooks";
import { ISSUE_TONE, type NewsletterIssue } from "./newsletterModel";
import { Box } from "./parts";

function Step({ issue }: { issue: NewsletterIssue }) {
  const read = issue.delivery
    ? ` · ${t("news.issues.read", { read: issue.delivery.platform_read, total: issue.delivery.recipients })}`
    : "";
  return (
    <li className="relative grid gap-0.5 py-1.5">
      <span aria-hidden="true" className="absolute top-3 -left-[15.5px] size-1.5 rounded-full bg-border-strong" />
      <span className="flex flex-wrap items-center justify-between gap-2">
        <span className="num text-sm font-medium text-fg">{formatInstant(issue.scheduled_for)}</span>
        <Badge tone={ISSUE_TONE[issue.status]}>{t(`news.issue.${issue.status}`)}</Badge>
      </span>
      <span className="num text-xs text-fg-2">{t("news.issues.audience", { count: issue.audience_count }) + read}</span>
    </li>
  );
}

export function IssueHistory({ spaceId, newsletterId }: { spaceId: string; newsletterId: string }) {
  const issues = useIssues(spaceId, newsletterId);
  const body = () => {
    if (issues.status === "pending") return <Skeleton className="h-16" />;
    if (issues.status === "error") return <p className="text-sm text-critical-fg">{t("news.issues.error")}</p>;
    if (!issues.items.length) return <p className="text-sm text-fg-2">{t("news.issues.empty")}</p>;
    return (
      <ol className="ml-1 grid max-h-64 overflow-y-auto border-l border-border pl-3">
        {issues.items.map((i) => (
          <Step key={i.issue_id} issue={i} />
        ))}
      </ol>
    );
  };
  return (
    <Box title={t("news.issues.title")}>
      {body()}
      <MoreButton
        more={issues.hasNextPage}
        busy={issues.isFetchingNextPage}
        onClick={() => void issues.fetchNextPage()}
      />
    </Box>
  );
}
