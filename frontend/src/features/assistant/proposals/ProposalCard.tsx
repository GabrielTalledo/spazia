// Tarjeta de una acción propuesta (FE-203..205, DLT-047): verbo claro, datos, vencimiento, decisión y resultado en una
// región viva. Sin vista equivalente en el MVP (no tenía escrituras); sigue las tarjetas de resultado del chat.
import { Clock, LoaderCircle } from "lucide-react";
import { useRef } from "react";
import { Badge } from "../../../components/ui/Badge";
import { t } from "../../../i18n";
import { useNow } from "../../../routes/panel/hooks/useNow";
import type { ProposedAction } from "./api";
import { useDecision } from "./hooks";
import { errorKey, remaining, statusOf, TONE, type Status } from "./model";
import { ProposalActions } from "./ProposalActions";
import { ProposalDetails } from "./ProposalDetails";

/** Texto del resultado: lo que responde el servidor al decidir o, si se reabre, lo que quedó guardado. */
function outcome(action: ProposedAction, status: Status, message: string | undefined): string {
  if (message) return message;
  if (status === "failed") return action.failure_message ?? "";
  if (status === "expired") return t("assistant.action.expiredHint");
  return status === "rejected" ? t("assistant.action.rejectedDone") : "";
}

function Feedback({ busy, error, message }: { busy: boolean; error: unknown; message: string }) {
  if (busy)
    return (
      <span className="flex items-center gap-2 text-fg-2">
        <LoaderCircle size={14} aria-hidden="true" className="motion-safe:animate-spin" />
        {t("assistant.action.working")}
      </span>
    );
  if (error) return <span className="text-critical-fg">{t(errorKey(error))}</span>;
  return message || null;
}

/** `onDecide` avisa antes de enviar la decisión, para que la bandeja no retire la tarjeta antes de su resultado. */
export function ProposalCard({ action, onDecide }: { action: ProposedAction; onDecide?: () => void }) {
  const now = useNow(15_000);
  const status = statusOf(action, now);
  const { confirm, reject } = useDecision(action.action_id);
  const card = useRef<HTMLElement>(null);
  const busy = confirm.isPending || reject.isPending;
  const decide = (mutation: typeof confirm | typeof reject) => {
    onDecide?.();
    mutation.mutate(undefined, { onSuccess: () => card.current?.focus() });
  };
  return (
    <article
      ref={card}
      tabIndex={-1}
      aria-label={t("assistant.action.card", { verb: action.summary.verb })}
      className="motion-fade grid min-w-0 gap-2 rounded-card border border-border-strong bg-surface p-(--pad-card)"
    >
      <header className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <p className="text-base font-semibold text-fg">{action.summary.verb}</p>
          <p className="text-sm text-fg-2">{action.summary.title}</p>
        </div>
        <Badge key={status} tone={TONE[status]} className="datum-flash">
          {t(`assistant.action.status.${status}`)}
        </Badge>
      </header>
      <ProposalDetails action={action} />
      {status === "pending" ? (
        <>
          <p className="num flex items-start gap-1 text-xs text-fg-2">
            <Clock size={12} aria-hidden="true" className="mt-0.5 shrink-0" />
            {`${remaining(action, now)} · ${t("assistant.action.pendingHint")}`}
          </p>
          <ProposalActions
            action={action}
            busy={busy}
            onConfirm={() => decide(confirm)}
            onReject={() => decide(reject)}
          />
        </>
      ) : null}
      <div role="status" aria-live="polite" className="text-sm text-fg">
        <Feedback
          busy={busy}
          error={confirm.error ?? reject.error}
          message={outcome(action, status, confirm.data?.message)}
        />
      </div>
    </article>
  );
}
