// Hilo de una conversación (FE-74): historial guardado, turno en curso y estados de carga, vencimiento y error.
// El turno en vivo se retira cuando el historial ya trae su respuesta, para no mostrarla dos veces.
import { ArrowDown, TriangleAlert } from "lucide-react";
import { ApiError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import type { ChatMessage } from "./api";
import { useConversation } from "./hooks";
import { LiveTurn } from "./LiveTurn";
import { Answer, Question } from "./Messages";
import type { Lookup } from "./present";
import { mergeTurn } from "./mergeTurn";
import type { Turn } from "./turn";
import { useStickToBottom } from "./useStickToBottom";

interface Props {
  conversationId: string | null;
  turn: Turn;
  lookup: Lookup;
  onRetry: () => void;
  empty: React.ReactNode;
}

function History({ messages, lookup }: { messages: ChatMessage[]; lookup: Lookup }) {
  return messages.map((message, i) =>
    message.role === "user" ? (
      <Question key={message.message_id ?? i} text={message.content} />
    ) : (
      <Answer
        key={message.message_id ?? i}
        text={message.content}
        results={message.tool_results ?? []}
        lookup={lookup}
      />
    ),
  );
}

export function Thread({ conversationId, turn, lookup, onRetry, empty }: Props) {
  const conversation = useConversation(conversationId);
  const { history, live } = mergeTurn(conversation.data?.messages ?? [], turn, conversationId);
  const { ref, away, toBottom, onScroll } = useStickToBottom(
    `${history.length}:${live ? turn.text.length + turn.tools.length : 0}`,
  );
  const loading = conversationId !== null && conversation.isPending && !live;
  const failed = conversation.isError && !live;
  const gone = conversation.error instanceof ApiError && conversation.error.status === 404;

  return (
    <div className="relative min-h-0 flex-1">
      <div
        ref={ref}
        onScroll={onScroll}
        role="log"
        aria-live="off"
        aria-label={t("assistant.chat.log")}
        tabIndex={0}
        className="h-full overflow-y-auto rounded-inner p-1"
      >
        {loading ? (
          <div aria-hidden="true" className="grid gap-2">
            <Skeleton className="ml-auto h-9 w-2/3" />
            <Skeleton className="h-24" />
          </div>
        ) : null}
        {failed ? (
          <EmptyState
            icon={TriangleAlert}
            title={t("assistant.chat.loadError")}
            hint={t(gone ? "assistant.chat.gone" : "state.errorHint")}
            action={gone ? undefined : <Button onClick={() => void conversation.refetch()}>{t("state.retry")}</Button>}
          />
        ) : null}
        {!loading && !failed && !live && history.length === 0 ? empty : null}
        <ol className="grid min-w-0 gap-3">
          <History messages={history} lookup={lookup} />
          {live ? <LiveTurn turn={turn} lookup={lookup} onRetry={onRetry} /> : null}
        </ol>
      </div>
      {away ? (
        <Button variant="outline" className="absolute bottom-2 left-1/2 -translate-x-1/2" onClick={toBottom}>
          <ArrowDown size={14} aria-hidden="true" />
          {t("assistant.chat.latest")}
        </Button>
      ) : null}
      <p role="status" className="sr-only">
        {turn.status === "done" ? t("assistant.chat.finished") : ""}
      </p>
    </div>
  );
}
