// Reductor puro de un turno en curso (FE-74): acumula pasos, texto, resultados y gráficos del flujo y su cierre.
// Importado y adaptado del MVP (asistente/turn.ts, DLT-029) a los eventos del contrato de Spazia.
import type { ChartSpec, Done, ToolResult } from "./api";
import { failureOf, type Failure } from "./failure";
import type { TurnEvent } from "./stream";

export interface Turn {
  status: "idle" | "streaming" | "done" | "failed" | "stopped";
  question: string;
  conversationId: string | null;
  tools: string[];
  text: string;
  results: ToolResult[];
  charts: ChartSpec[];
  done: Done | null;
  failure: Failure | null;
}

export const IDLE: Turn = {
  status: "idle",
  question: "",
  conversationId: null,
  tools: [],
  text: "",
  results: [],
  charts: [],
  done: null,
  failure: null,
};

export type TurnAction =
  | { type: "start"; question: string; conversationId: string | null }
  | { type: "conversation"; conversationId: string }
  | { type: "event"; event: TurnEvent }
  | { type: "fail"; failure: Failure }
  | { type: "stop" }
  /** El flujo se cerró: sin cierre explícito se trata como corte de red. */
  | { type: "end" }
  | { type: "clear" };

// Cadenas de `if` y no `switch`: el analizador de ESLint del proyecto no entrega tokens y marca casos repetidos.
function applyEvent(turn: Turn, event: TurnEvent): Turn {
  if (event.type === "delta") return { ...turn, text: turn.text + event.text };
  if (event.type === "tool") return { ...turn, tools: [...turn.tools, event.tool] };
  if (event.type === "result") return { ...turn, results: [...turn.results, event.result] };
  if (event.type === "chart") return { ...turn, charts: [...turn.charts, event.chart] };
  if (event.type === "done") return { ...turn, status: "done", done: event.done };
  return { ...turn, status: "failed", failure: failureOf(event.problem.code) };
}

export function turnReducer(turn: Turn, action: TurnAction): Turn {
  if (action.type === "start")
    return { ...IDLE, status: "streaming", question: action.question, conversationId: action.conversationId };
  if (action.type === "clear") return IDLE;
  if (turn.status !== "streaming") return turn;
  if (action.type === "conversation") return { ...turn, conversationId: action.conversationId };
  if (action.type === "event") return applyEvent(turn, action.event);
  if (action.type === "fail") return { ...turn, status: "failed", failure: action.failure };
  if (action.type === "stop") return { ...turn, status: "stopped" };
  return { ...turn, status: "failed", failure: failureOf("network") };
}
