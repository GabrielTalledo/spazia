// Panel de conversación (FE-74): hilo, caja de pregunta y avisos de contenido generado y proveedor externo (R15).
// Adaptado del MVP (asistente/Workspace, DLT-029).
import { MessagesSquare } from "lucide-react";
import { useState } from "react";
import { t } from "../../i18n";
import { Module } from "../notifications/parts";
import type { Quota } from "./api";
import { Composer } from "./Composer";
import { Disclosure } from "./Notices";
import type { Lookup } from "./present";
import { Thread } from "./Thread";
import type { useTurn } from "./useTurn";
import { Welcome } from "./Welcome";

interface Props {
  conversationId: string | null;
  assistant: ReturnType<typeof useTurn>;
  role: Quota["role"];
  lookup: Lookup;
}

export function ChatPanel({ conversationId, assistant, role, lookup }: Props) {
  const [draft, setDraft] = useState("");
  const { turn, send, stop } = assistant;
  const busy = turn.status === "streaming";

  const ask = (question: string) => {
    if (busy) return;
    setDraft("");
    void send(question.trim(), conversationId);
  };

  return (
    <Module
      icon={MessagesSquare}
      title={t("assistant.chat.label")}
      className="h-[calc(100dvh-5rem)] max-h-[56rem] min-h-[30rem] lg:h-[calc(100dvh-12rem)]"
    >
      <Thread
        conversationId={conversationId}
        turn={turn}
        lookup={lookup}
        onRetry={() => void send(turn.question, turn.conversationId)}
        empty={<Welcome role={role} onAsk={ask} />}
      />
      <Composer value={draft} onChange={setDraft} onSend={() => ask(draft)} onStop={stop} busy={busy} />
      <Disclosure />
    </Module>
  );
}
