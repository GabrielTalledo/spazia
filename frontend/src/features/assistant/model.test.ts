// Pruebas de la lógica del asistente (FE-74, FE-84, FE-85, SPEC-019 R5, R6, R9, R15): cupo y modo, fallos, flujo de
// eventos, turno, historial, consultas guiadas, texto sin enlaces y presentación de resultados sin códigos internos.
import { describe, expect, it } from "vitest";
import { registerMessages, t } from "../../i18n";
import { assistantMessages } from "../../i18n/es/assistant";
import { variables } from "../../i18n/es/variables";
import type { GuidedQuery, Quota, ToolResult } from "./api";
import { chartKind, chartRows } from "./chartModel";
import { failureOf } from "./failure";
import { initialValues, toRun, validate } from "./guided";
import { mergeTurn } from "./mergeTurn";
import { budgetMeters, modeOf } from "./quota";
import { describeResult } from "./results";
import { createEventParser, type TurnEvent } from "./stream";
import { toBlocks } from "./text";
import { IDLE, turnReducer } from "./turn";

registerMessages(assistantMessages);

const quota = (over: Partial<Quota>): Quota => ({
  mode: "ai",
  reason: null,
  role: "user",
  questions_limit: 5,
  questions_used: 1,
  questions_remaining: 4,
  resets_at: "2026-11-29T05:00:00Z",
  ...over,
});

describe("cupo y modo (FE-84, FE-85)", () => {
  it("permite preguntar con cupo disponible", () => {
    expect(modeOf(quota({}))).toEqual({ canAsk: true, capped: false, reason: null });
  });

  it("bloquea al visitante sin preguntas y lo trata como tope", () => {
    const mode = modeOf(quota({ questions_remaining: 0, questions_used: 5 }));
    expect(mode).toEqual({ canAsk: false, capped: true, reason: "assistant.reason.quotaExhausted" });
  });

  it("distingue el modo sin IA por interruptor del tope", () => {
    expect(modeOf(quota({ mode: "no_ai", reason: "ai_disabled" }))).toMatchObject({ canAsk: false, capped: false });
    expect(modeOf(quota({ mode: "no_ai", reason: "space_cap_reached" }))).toMatchObject({ capped: true });
  });

  it("no limita por preguntas a quien opera y avisa desde el 80 % del presupuesto", () => {
    const operator = quota({
      role: "operator",
      questions_remaining: 0,
      daily_budget_usd: 1,
      daily_spent_usd: 0.8,
      monthly_budget_usd: 10,
      monthly_spent_usd: 1,
    });
    expect(modeOf(operator).canAsk).toBe(true);
    expect(budgetMeters(operator).map((m) => m.near)).toEqual([true, false]);
    expect(budgetMeters(quota({ daily_budget_usd: 1, daily_spent_usd: 1 }))).toEqual([]);
  });
});

describe("fallos y flujo (FE-74)", () => {
  it("traduce códigos conocidos y no inventa para los desconocidos", () => {
    expect(failureOf("rate_limited", 10, 1000)).toEqual({
      message: "assistant.failure.rate",
      retryable: true,
      retryAt: 11_000,
    });
    expect(failureOf("quota_exhausted").retryable).toBe(false);
    expect(failureOf("algo_nuevo").message).toBe("assistant.failure.generic");
    expect(failureOf("toString").message).toBe("assistant.failure.generic");
  });

  it("analiza eventos cortados en cualquier punto y con CRLF", () => {
    const events: TurnEvent[] = [];
    const push = createEventParser((e) => events.push(e));
    const body = 'event: message.delta\r\ndata: {"text":"Hola"}\r\n\r\nevent: otro\ndata: {}\n\nevent: message.delta\n';
    for (const char of body) push(char);
    push('data: no es válido\n\nevent: error\ndata: {"code":"provider_unavailable"}\n\n');
    expect(events).toEqual([
      { type: "delta", text: "Hola" },
      { type: "problem", problem: { code: "provider_unavailable" } },
    ]);
  });

  it("acumula el turno y trata un cierre sin final como corte", () => {
    let turn = turnReducer(IDLE, { type: "start", question: "¿Hay franjas?", conversationId: "c1" });
    turn = turnReducer(turn, { type: "event", event: { type: "tool", tool: "get_availability" } });
    turn = turnReducer(turn, { type: "event", event: { type: "delta", text: "Sí" } });
    expect(turn).toMatchObject({ status: "streaming", text: "Sí", tools: ["get_availability"] });
    expect(turnReducer(turn, { type: "end" }).failure?.message).toBe("assistant.failure.network");
    const done = turnReducer(turn, { type: "event", event: { type: "done", done: { message_id: "m2" } } });
    expect(turnReducer(done, { type: "end" }).status).toBe("done");
  });

  it("no duplica la pregunta ni la respuesta ya guardadas", () => {
    const turn = turnReducer(IDLE, { type: "start", question: "Hola", conversationId: "c1" });
    const asked = { role: "user" as const, content: "Hola", created_at: "2026-11-28T10:00:00Z" };
    expect(mergeTurn([asked], turn, "c1")).toMatchObject({ history: [], live: true });
    expect(mergeTurn([asked], turn, "c2")).toMatchObject({ history: [asked], live: false });
    const done = turnReducer(turn, { type: "event", event: { type: "done", done: { message_id: "m2" } } });
    const answer = { ...asked, role: "assistant" as const, message_id: "m2" };
    expect(mergeTurn([asked, answer], done, "c1").live).toBe(false);
  });
});

describe("presentación (SPEC-019 R5, R15)", () => {
  it("quita enlaces, imágenes y marcado de la respuesta", () => {
    expect(toBlocks("## Hoy\nVe [aquí](http://x.test) ![i](http://x.test/i.png)**bien**\n\n- uno\n- dos")).toEqual([
      { kind: "p", text: "Hoy Ve aquí bien" },
      { kind: "list", items: ["uno", "dos"] },
    ]);
  });

  it("rotula el contenido generado y avisa del proveedor externo", () => {
    expect(t("assistant.generated")).toBe("Contenido elaborado por IA");
    expect(t("assistant.provider")).toContain("fuera del país");
  });

  const result = (tool: string, data: object): ToolResult => ({
    result_id: "r1",
    tool,
    data: data as ToolResult["data"],
    generated_at: "2026-11-28T15:00:00Z",
  });

  it("presenta cifras ausentes como «Sin dato» y sin nombres internos", () => {
    const model = describeResult(
      result("summarize_variable", {
        variable: "temp_c",
        mean: 21.5,
        min: null,
        max: 25,
        p50: 21,
        p90: 24,
        p95: 24.5,
        n: 10,
      }),
      () => ({ unit: "°C", digits: 1 }),
    );
    const values = model?.facts?.map((f) => f.value) ?? [];
    expect(values[0]).toBe(variables["variable.tempC"]);
    expect(values).toContain("21.5 °C");
    expect(values).toContain("Sin dato");
    expect(JSON.stringify(model)).not.toContain("temp_c");
  });

  it("numera los grupos que no son fechas para no mostrar identificadores", () => {
    const model = describeResult(
      result("reservation_stats", {
        groups: [
          {
            key: "5f0c7b1e-0000-4000-8000-000000000001",
            indicators: [{ indicator_code: "IND-17", day: "2026-11-01", value: 3, completeness: 1 }],
          },
        ],
      }),
      () => undefined,
    );
    expect(model?.table?.rows[0]?.slice(0, 2)).toEqual(["Grupo 1", "Reservas por usuario"]);
  });

  it("no muestra a medias una herramienta desconocida o con otra forma", () => {
    expect(describeResult(result("otra", {}), () => undefined)).toBeNull();
    expect(describeResult(result("list_alerts", {}), () => undefined)).toBeNull();
  });

  it("alinea las series del gráfico y deja los huecos", () => {
    const spec = {
      chart_type: "line" as const,
      x_kind: "time" as const,
      title: "Temperatura",
      result_ids: ["r1"],
      series: [
        { name: "a", points: [["2026-11-28T11:00:00Z", 2]] as [string, number][] },
        { name: "b", points: [["2026-11-28T10:00:00Z", 1]] as [string, number][] },
      ],
    };
    expect(chartKind(spec)).toBe("line");
    expect(chartRows(spec).map((r) => r.values)).toEqual([
      [null, 1],
      [2, null],
    ]);
  });
});

describe("consultas guiadas (SPEC-019 R9)", () => {
  const query: GuidedQuery = {
    guided_query_key: "compare_periods",
    label: "Comparar periodos",
    description: "Compara dos fechas",
    chartable: true,
    params: [
      { name: "space_id", required: true },
      { name: "from", required: true },
      { name: "to", required: true },
    ],
  };
  const values = initialValues(Date.parse("2026-11-28T03:00:00Z"));

  it("usa el día del espacio y envía solo los campos declarados", () => {
    expect(values.date).toBe("2026-11-27");
    expect(toRun(query, values, "s1")).toEqual({
      space_id: "s1",
      from: "2026-11-21T00:00:00-05:00",
      to: "2026-11-27T23:59:59-05:00",
    });
  });

  it("valida obligatorios y orden del rango", () => {
    expect(validate(query, { ...values, from: "" })).toEqual({ from: "assistant.guided.required" });
    expect(validate(query, { ...values, to: "2026-11-01" })).toEqual({ to: "assistant.guided.rangeOrder" });
  });
});
