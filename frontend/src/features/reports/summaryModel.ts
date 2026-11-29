// Modelo puro del resumen de un reporte (FE-115, DLT-019): trozos de cada párrafo con sus cifras verificadas o no, estado
// publicable y texto del fallo por código. Las posiciones del servidor son UTF-16, igual que las cadenas de JavaScript.
import { ProblemError } from "../../api/http";
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key } from "../../i18n";
import type { Report, ReportInsightSet, ReportSummary, SummaryParagraph } from "./api";

export interface Piece {
  text: string;
  /** `undefined`: texto corrido; `true`: cifra comprobada con los datos; `false`: cifra que no coincide. */
  verified?: boolean;
  fact?: string | null;
}

/** Parte el párrafo en trozos ordenados; una cifra con posiciones fuera del texto o solapada se ignora sin romper la lectura. */
export function pieces(p: SummaryParagraph): Piece[] {
  const out: Piece[] = [];
  let at = 0;
  for (const f of [...p.figures].sort((a, b) => a.start - b.start)) {
    if (f.start < at || f.end > p.text.length || f.end <= f.start) continue;
    if (f.start > at) out.push({ text: p.text.slice(at, f.start) });
    out.push({ text: p.text.slice(f.start, f.end), verified: f.verified, fact: f.fact_label });
    at = f.end;
  }
  if (at < p.text.length) out.push({ text: p.text.slice(at) });
  return out;
}

/** Solo los reportes de periodo admiten resumen; el parte diario tiene su propio flujo (SPEC-021). */
export const canSummarize = (r: Pick<Report, "kind" | "status">) =>
  r.status === "ready" && (r.kind === "weekly" || r.kind === "monthly" || r.kind === "custom" || r.kind === "bulletin");

export const STATUS: Record<ReportSummary["status"], { key: Key; tone: BadgeTone }> = {
  draft: { key: "reports.summary.status.draft", tone: "accent" },
  blocked: { key: "reports.summary.status.blocked", tone: "critical" },
  published: { key: "reports.summary.status.published", tone: "ok" },
};

/** El resumen puede publicarse solo en borrador, sin cifras sin verificar y vigente respecto del reporte. */
export const canPublish = (s: ReportSummary) => s.status === "draft" && s.unverified_count === 0 && !s.stale;

/** Bloques con al menos un punto, en el orden de lectura; los vacíos no se muestran. */
export function insightBlocks(set: ReportInsightSet | undefined) {
  if (!set) return [];
  const blocks: { title: Key; points: ReportInsightSet["findings"] }[] = [
    { title: "reports.summary.insights.findings", points: set.findings },
    { title: "reports.summary.insights.conclusions", points: set.conclusions },
    { title: "reports.summary.insights.recommendations", points: set.recommendations },
  ];
  return blocks.filter((b) => b.points.length > 0);
}

const CODES: Record<string, Key> = {
  ai_disabled: "reports.summary.err.disabled",
  ai_unavailable: "reports.summary.err.unavailable",
  report_not_ready: "reports.summary.err.notReady",
  report_kind_not_supported: "reports.summary.err.kind",
  summary_published: "reports.summary.err.published",
  summary_stale: "reports.summary.err.stale",
  unverified_figures: "reports.summary.err.unverified",
  budget_exhausted: "reports.summary.err.budget",
  space_cap_reached: "reports.summary.err.budget",
  platform_budget_exhausted: "reports.summary.err.budget",
  regeneration_limit: "reports.summary.err.limit",
};

/** Texto del fallo según el código del servidor; nunca el detalle crudo. */
export function summaryError(e: unknown): Key {
  if (e instanceof ProblemError) {
    const known = e.problem.code ? CODES[e.problem.code] : undefined;
    if (known) return known;
    if (e.status === 403) return "reports.summary.err.forbidden";
    if (e.status === 429) return "reports.summary.err.budget";
  }
  return "reports.summary.err.generic";
}
