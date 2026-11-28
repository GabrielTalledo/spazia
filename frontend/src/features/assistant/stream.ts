// Envío de una pregunta y lectura de su respuesta en flujo de eventos (FE-74, SPEC-019 R10): analizador incremental
// del formato de eventos del servidor y traducción a eventos tipados para el reductor del turno.
import { csrfToken, ProblemError, type ProblemBody } from "../../api/http";
import { conversationUrl, type ChartSpec, type ChatRequest, type Done, type Problem, type ToolResult } from "./api";

export type TurnEvent =
  | { type: "delta"; text: string }
  | { type: "tool"; tool: string }
  | { type: "result"; result: ToolResult }
  | { type: "chart"; chart: ChartSpec }
  | { type: "done"; done: Done }
  | { type: "problem"; problem: Partial<Problem> };

/** Rechazo antes de abrir el flujo, con la espera que indique `Retry-After`. */
export class RejectedError extends ProblemError {
  readonly retryAfter: number | null;
  constructor(status: number, problem: ProblemBody, retryAfter: number | null) {
    super(status, problem);
    this.retryAfter = retryAfter;
  }
}

function toEvent(name: string, data: unknown): TurnEvent | null {
  const d = data as Record<string, unknown>;
  if (name === "message.delta") return { type: "delta", text: String(d.text ?? "") };
  if (name === "tool.call") return { type: "tool", tool: String(d.tool ?? "") };
  if (name === "tool.result") return { type: "result", result: data as ToolResult };
  if (name === "chart") return { type: "chart", chart: data as ChartSpec };
  if (name === "message.done") return { type: "done", done: data as Done };
  if (name === "error") return { type: "problem", problem: data as Partial<Problem> };
  return null;
}

function parseBlock(block: string): TurnEvent | null {
  let name = "message";
  const data: string[] = [];
  for (const line of block.split("\n")) {
    if (line.startsWith("event:")) name = line.slice(6).trim();
    else if (line.startsWith("data:")) data.push(line.slice(5).replace(/^ /, ""));
  }
  if (data.length === 0) return null;
  try {
    return toEvent(name, JSON.parse(data.join("\n")));
  } catch {
    return null; // Un bloque ilegible no interrumpe el flujo; si falta el cierre, el turno termina como fallido.
  }
}

/** Analizador incremental: acepta trozos cortados en cualquier punto y finales de línea CRLF. */
export function createEventParser(onEvent: (event: TurnEvent) => void): (chunk: string) => void {
  let buffer = "";
  return (chunk) => {
    buffer = (buffer + chunk).replace(/\r\n/g, "\n");
    let corte = buffer.indexOf("\n\n");
    while (corte >= 0) {
      const event = parseBlock(buffer.slice(0, corte));
      buffer = buffer.slice(corte + 2);
      if (event) onEvent(event);
      corte = buffer.indexOf("\n\n");
    }
  };
}

export async function streamMessage(
  conversationId: string,
  body: ChatRequest,
  options: { signal: AbortSignal; onEvent: (event: TurnEvent) => void },
): Promise<void> {
  const response = await fetch(`${conversationUrl(conversationId)}/messages`, {
    method: "POST",
    credentials: "same-origin",
    headers: { Accept: "text/event-stream", "Content-Type": "application/json", "X-CSRF-Token": csrfToken() },
    body: JSON.stringify(body),
    signal: options.signal,
  });
  if (!response.ok) {
    const problem = (await response.json().catch(() => ({}))) as ProblemBody;
    const wait = Number(response.headers.get("Retry-After"));
    throw new RejectedError(response.status, problem, Number.isFinite(wait) && wait > 0 ? wait : null);
  }
  const reader = response.body?.getReader();
  if (!reader) return;
  const decoder = new TextDecoder();
  const push = createEventParser(options.onEvent);
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    push(decoder.decode(value, { stream: true }));
  }
  push(`${decoder.decode()}\n\n`);
}
