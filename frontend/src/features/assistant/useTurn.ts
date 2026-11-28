// Turno en curso (FE-74): crea la conversación en la primera pregunta, consume el flujo, permite detenerlo y al
// terminar refresca historial, conversación y cupo. Adaptado del MVP (asistente/useAssistantTurn.ts, DLT-029).
import { useQueryClient } from "@tanstack/react-query";
import { useCallback, useEffect, useReducer, useRef } from "react";
import { ProblemError } from "../../api/http";
import { createConversation, getConversation } from "./api";
import { failureOf } from "./failure";
import { akeys } from "./hooks";
import { RejectedError, streamMessage } from "./stream";
import { IDLE, turnReducer, type TurnAction } from "./turn";

function toFailure(error: unknown) {
  if (error instanceof RejectedError) return failureOf(error.problem.code, error.retryAfter, Date.now());
  if (error instanceof ProblemError) return failureOf(error.problem.code);
  return failureOf("network");
}

export function useTurn(spaceId: string, onConversation: (id: string) => void) {
  const [turn, dispatch] = useReducer(turnReducer, IDLE);
  const control = useRef<AbortController | null>(null);
  const client = useQueryClient();

  useEffect(() => () => control.current?.abort(), []);

  const send = useCallback(
    async (question: string, conversationId: string | null) => {
      control.current?.abort();
      const current = new AbortController();
      control.current = current;
      const act = (action: TurnAction) => {
        if (control.current === current) dispatch(action);
      };
      act({ type: "start", question, conversationId });
      let id = conversationId;
      try {
        if (!id) {
          id = (await createConversation(spaceId)).conversation_id;
          act({ type: "conversation", conversationId: id });
          onConversation(id);
        }
        await streamMessage(
          id,
          { content: question, space_id: spaceId || undefined },
          { signal: current.signal, onEvent: (event) => act({ type: "event", event }) },
        );
        act({ type: "end" });
      } catch (error) {
        act(current.signal.aborted ? { type: "stop" } : { type: "fail", failure: toFailure(error) });
      } finally {
        void client.invalidateQueries({ queryKey: akeys.quota });
        void client.invalidateQueries({ queryKey: akeys.conversations });
        if (id) {
          const key = akeys.conversation(id);
          await client
            .fetchQuery({ queryKey: key, queryFn: () => getConversation(key[2]), staleTime: 0 })
            .catch(() => null);
        }
      }
    },
    [client, onConversation, spaceId],
  );

  const stop = useCallback(() => {
    control.current?.abort();
    dispatch({ type: "stop" });
  }, []);

  const clear = useCallback(() => {
    control.current?.abort();
    control.current = null;
    dispatch({ type: "clear" });
  }, []);

  return { turn, send, stop, clear };
}
