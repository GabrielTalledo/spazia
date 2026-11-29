// Texto que se va a enviar, para decidir con el contenido a la vista (FE-34).
import { useQuery } from "@tanstack/react-query";
import { Link } from "react-router";
import { SPACE_PARAM } from "../../app/useSpaces";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { listNotices } from "./api";
import type { SendApproval } from "./newsletterModel";

export interface SpaceRef {
  name: string;
  slug: string;
}

export function ApprovalMessage({ approval, space }: { approval: SendApproval; space?: SpaceRef }) {
  const isNotice = approval.subject_kind === "notice";
  const notices = useQuery({
    queryKey: ["comms", "approval-notices", approval.space_id],
    queryFn: ({ signal }) => listNotices(approval.space_id, { signal }),
    enabled: isNotice,
  });
  const notice = notices.data?.find((n) => n.notice_id === approval.subject_id);
  const body = () => {
    if (!isNotice)
      return (
        <p className="text-sm text-fg">
          {t("appr.messageNewsletter")}{" "}
          {space ? (
            <Link className="font-medium underline" to={`/ops/newsletters?${SPACE_PARAM}=${space.slug}`}>
              {t("appr.messageLink")}
            </Link>
          ) : null}
        </p>
      );
    if (notices.isPending) return <Skeleton className="h-10" />;
    return (
      <p className="max-h-48 overflow-y-auto text-sm break-words whitespace-pre-line text-fg">
        {notice?.body ?? t("appr.messageMissing")}
      </p>
    );
  };
  return (
    <div className="grid gap-1 rounded-control bg-sunken p-2">
      <p className="text-xs font-medium text-fg-2">{t("appr.message")}</p>
      {body()}
    </div>
  );
}
