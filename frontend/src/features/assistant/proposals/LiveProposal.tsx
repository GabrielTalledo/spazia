// Propuesta dentro del chat: se lee del servidor para mostrar su estado vigente, nunca lo que dijo el modelo (FE-203).
import { TriangleAlert } from "lucide-react";
import { useEffect, useRef } from "react";
import { ApiError } from "../../../api/http";
import { Button } from "../../../components/ui/Button";
import { Skeleton } from "../../../components/ui/Skeleton";
import { t } from "../../../i18n";
import { useProposal } from "./hooks";
import { ProposalCard } from "./ProposalCard";

export function LiveProposal({ actionId }: { actionId: string }) {
  const query = useProposal(actionId);
  const box = useRef<HTMLDivElement>(null);
  const open = query.data?.status === "pending";
  // La tarjeta llega después del texto y crece: sin esto sus botones quedan fuera de la conversación visible.
  useEffect(() => {
    if (open) box.current?.scrollIntoView?.({ block: "nearest" });
  }, [open]);
  if (query.data)
    return (
      <div ref={box} className="min-w-0">
        <ProposalCard action={query.data} />
      </div>
    );
  if (query.isPending)
    return (
      <div role="status">
        <span className="sr-only">{t("assistant.action.loading")}</span>
        <Skeleton className="h-32" />
      </div>
    );
  const gone = query.error instanceof ApiError && query.error.status === 404;
  return (
    <div role="alert" className="flex flex-wrap items-center gap-2 rounded-card border border-border p-2 text-sm">
      <TriangleAlert size={14} aria-hidden="true" className="text-warn" />
      <span className="text-fg">{t(gone ? "assistant.action.error.gone" : "assistant.action.loadError")}</span>
      {gone ? null : (
        <Button variant="outline" onClick={() => void query.refetch()}>
          {t("state.retry")}
        </Button>
      )}
    </div>
  );
}
