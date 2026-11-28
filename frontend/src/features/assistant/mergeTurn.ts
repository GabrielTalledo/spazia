// Unión pura del historial guardado con el turno en vivo (FE-74): sin duplicar la pregunta ni la respuesta.
import type { ChatMessage } from "./api";
import type { Turn } from "./turn";

export function mergeTurn(messages: ChatMessage[], turn: Turn, conversationId: string | null) {
  const mine = turn.status !== "idle" && turn.conversationId === conversationId;
  const saved = turn.done !== null && messages.some((m) => m.message_id === turn.done?.message_id);
  if (!mine || saved) return { history: messages, live: false };
  const last = messages.at(-1);
  const repeated = last?.role === "user" && last.content === turn.question;
  return { history: repeated ? messages.slice(0, -1) : messages, live: true };
}
