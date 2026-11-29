// Pruebas del resumen de reportes (FE-115, DLT-019): trozos con cifras marcadas, publicación y códigos de fallo.
import { describe, expect, it } from "vitest";
import { ProblemError } from "../../api/http";
import type { ReportSummary } from "./api";
import { canPublish, canSummarize, insightBlocks, pieces, summaryError } from "./summaryModel";

const fig = (start: number, end: number, verified: boolean) => ({ text: "x", start, end, verified });
const summary = (over: Partial<ReportSummary>): ReportSummary => ({
  summary_id: "a",
  report_id: "b",
  content_hash: "0".repeat(64),
  status: "draft",
  paragraphs: [],
  unverified_count: 0,
  model: "m",
  prompt_version: "v1",
  generated_at: "2026-11-28T00:00:00Z",
  published_at: null,
  cached: false,
  stale: false,
  ...over,
});

describe("pieces", () => {
  it("separa el texto corrido de las cifras y conserva su estado", () => {
    const out = pieces({ text: "Hubo 12 visitas y 3 alertas.", figures: [fig(5, 7, true), fig(18, 19, false)] });
    expect(out.map((p) => p.text)).toEqual(["Hubo ", "12", " visitas y ", "3", " alertas."]);
    expect(out.map((p) => p.verified)).toEqual([undefined, true, undefined, false, undefined]);
  });
  it("ignora posiciones fuera del texto o solapadas sin perder texto", () => {
    const out = pieces({ text: "abc", figures: [fig(1, 99, true), fig(0, 2, true), fig(1, 3, false)] });
    expect(out.map((p) => p.text).join("")).toBe("abc");
  });
});

describe("publicación", () => {
  it("solo se publica un borrador vigente sin cifras sin verificar", () => {
    expect(canPublish(summary({}))).toBe(true);
    expect(canPublish(summary({ status: "blocked", unverified_count: 1 }))).toBe(false);
    expect(canPublish(summary({ stale: true }))).toBe(false);
    expect(canPublish(summary({ status: "published" }))).toBe(false);
  });
  it("el parte diario no admite resumen", () => {
    expect(canSummarize({ kind: "daily", status: "ready" })).toBe(false);
    expect(canSummarize({ kind: "weekly", status: "ready" })).toBe(true);
    expect(canSummarize({ kind: "weekly", status: "running" })).toBe(false);
  });
});

describe("insightBlocks", () => {
  it("muestra solo los bloques con puntos, en orden de lectura", () => {
    const point = { text: "t", basis: ["b"] };
    const blocks = insightBlocks({ findings: [point], conclusions: [], recommendations: [point], omitted_count: 1 });
    expect(blocks.map((b) => b.title)).toEqual([
      "reports.summary.insights.findings",
      "reports.summary.insights.recommendations",
    ]);
    expect(insightBlocks(undefined)).toEqual([]);
  });
});

describe("summaryError", () => {
  it("traduce el código del servidor", () => {
    expect(summaryError(new ProblemError(409, { code: "ai_disabled" }))).toBe("reports.summary.err.disabled");
    expect(summaryError(new ProblemError(409, { code: "unverified_figures" }))).toBe("reports.summary.err.unverified");
    expect(summaryError(new ProblemError(429, { code: "regeneration_limit" }))).toBe("reports.summary.err.limit");
    expect(summaryError(new Error("x"))).toBe("reports.summary.err.generic");
  });
});
