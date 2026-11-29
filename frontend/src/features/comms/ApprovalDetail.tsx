// Detalle de una solicitud de envío masivo: a quién llega, qué dice y la decisión con confirmación o motivo (FE-34).
// Base: el panel de entrega de avisos; el prototipo no tenía aprobaciones (DLT-029).
import { Check, Users, X } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Toast } from "../notifications/parts";
import { ApprovalMessage, type SpaceRef } from "./ApprovalMessage";
import { DecisionDialogs, type Asking } from "./DecisionDialogs";
import { formatInstant } from "./model";
import { decisionFailure, useDecision } from "./newsletterHooks";
import { APPROVAL_TONE, type SendApproval } from "./newsletterModel";
import { Box } from "./parts";

function Facts({ approval, space }: { approval: SendApproval; space?: SpaceRef }) {
  const facts: [string, string | undefined | null][] = [
    [t("appr.space"), space?.name],
    [t("appr.requester"), approval.requested_by_display],
    [t("appr.requested"), formatInstant(approval.requested_at)],
    [t("appr.decided"), approval.decided_at ? formatInstant(approval.decided_at) : null],
    [t("appr.reason"), approval.reason],
  ];
  return (
    <dl className="grid gap-x-4 gap-y-1 sm:grid-cols-2">
      {facts.map(([label, value]) =>
        value ? (
          <div key={label}>
            <dt className="text-xs text-fg-2">{label}</dt>
            <dd className="num text-sm break-words text-fg">{value}</dd>
          </div>
        ) : null,
      )}
    </dl>
  );
}

export function ApprovalDetail({
  approval,
  space,
  onDone,
}: {
  approval: SendApproval;
  space?: SpaceRef;
  onDone: (text: string) => void;
}) {
  const decision = useDecision();
  const [asking, setAsking] = useState<Asking>(null);
  const decide = (reason?: string) => {
    setAsking(null);
    decision.mutate(
      { approvalId: approval.approval_id, reason },
      { onSuccess: () => onDone(t(reason === undefined ? "appr.done.approved" : "appr.done.rejected")) },
    );
  };

  return (
    <Box
      title={t("appr.detail")}
      aside={<Badge tone={APPROVAL_TONE[approval.status]}>{t(`appr.status.${approval.status}`)}</Badge>}
    >
      <div className="grid gap-0.5">
        <p className="text-xs text-fg-2">{t(`appr.kind.${approval.subject_kind}`)}</p>
        <p className="text-base font-semibold break-words text-fg">{approval.title}</p>
      </div>
      <p className="flex flex-wrap items-center gap-2 rounded-control bg-accent-soft px-2 py-1.5 text-sm text-fg">
        <Users size={14} aria-hidden="true" className="shrink-0 text-accent" />
        <span>{t("appr.audience")}</span>
        <span className="num font-semibold">{t("appr.people", { count: approval.audience_count })}</span>
      </p>
      <Facts approval={approval} space={space} />
      <ApprovalMessage approval={approval} space={space} />
      <Toast text={decision.error ? t(decisionFailure(decision.error)) : null} error collapse />
      {approval.status === "pending" ? (
        <div className="flex flex-wrap justify-end gap-2">
          <Button variant="outline" disabled={decision.isPending} onClick={() => setAsking("reject")}>
            <X size={14} aria-hidden="true" />
            {t("appr.reject")}
          </Button>
          <Button disabled={decision.isPending} onClick={() => setAsking("approve")}>
            <Check size={14} aria-hidden="true" />
            {t("appr.approve")}
          </Button>
        </div>
      ) : null}
      <DecisionDialogs
        asking={asking}
        count={approval.audience_count}
        onClose={() => setAsking(null)}
        onDecide={decide}
      />
    </Box>
  );
}
