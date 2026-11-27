// Modelo de los reportes (FE-73): periodos por tipo calculados en la fecha de Lima, secciones elegibles, tonos de estado y
// validación. Sin red ni React, para probarlo aislado.
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key } from "../../i18n";
import type { ReportCreate, ReportFormat, ReportKind, ReportSection, ReportStatus } from "./api";

/** Un año como máximo (el servidor lo exige). */
export const MAX_DAYS = 366;
export const REQUEST_KINDS: readonly ReportKind[] = ["daily", "weekly", "monthly", "custom"];
export const FORMATS: readonly ReportFormat[] = ["pdf", "xlsx", "csv"];
export const SECTIONS: readonly ReportSection[] = [
  "summary",
  "environment",
  "occupancy",
  "booking",
  "alerts",
  "data_quality", // permitido-termino: clave de catálogo
];

export const KIND_LABEL: Record<ReportKind, Key> = {
  daily: "reports.kind.daily",
  weekly: "reports.kind.weekly",
  monthly: "reports.kind.monthly",
  custom: "reports.kind.custom",
  bulletin: "reports.kind.bulletin",
};
export const SECTION_LABEL: Record<ReportSection, Key> = {
  summary: "reports.section.summary",
  environment: "reports.section.environment",
  occupancy: "reports.section.occupancy",
  booking: "reports.section.booking",
  alerts: "reports.section.alerts",
  data_quality: "reports.section.data_quality", // permitido-termino: clave de catálogo
};
export const STATUS_LABEL: Record<ReportStatus, { key: Key; tone: BadgeTone }> = {
  queued: { key: "reports.status.queued", tone: "nodata" },
  running: { key: "reports.status.running", tone: "accent" },
  ready: { key: "reports.status.ready", tone: "ok" },
  failed: { key: "reports.status.failed", tone: "critical" },
};

const iso = (d: Date) => d.toISOString().slice(0, 10);
const addDays = (d: Date, n: number) => new Date(d.getTime() + n * 86_400_000);

/** Fecha de hoy en Lima (`AAAA-MM-DD`), que es la del día de operación. */
export function limaToday(now = new Date()): string {
  return new Intl.DateTimeFormat("sv-SE", { timeZone: "America/Lima" }).format(now);
}

/** Periodo cerrado de cada tipo: ayer, los 7 días terminados ayer o el mes anterior completo. */
export function presetPeriod(kind: ReportKind, today: string): { start: string; end: string } | null {
  const hoy = new Date(`${today}T00:00:00Z`);
  const ayer = addDays(hoy, -1);
  if (kind === "daily") return { start: iso(ayer), end: iso(ayer) };
  if (kind === "weekly") return { start: iso(addDays(ayer, -6)), end: iso(ayer) };
  if (kind === "monthly") {
    const primero = new Date(Date.UTC(hoy.getUTCFullYear(), hoy.getUTCMonth() - 1, 1));
    const ultimo = new Date(Date.UTC(hoy.getUTCFullYear(), hoy.getUTCMonth(), 0));
    return { start: iso(primero), end: iso(ultimo) };
  }
  return null;
}

export interface ReportForm {
  kind: ReportKind;
  start: string;
  end: string;
  format: ReportFormat;
  sections: ReportSection[];
}
export type ReportErrors = Partial<Record<"start" | "end" | "sections", Key>>;

export function newForm(today: string): ReportForm {
  const p = presetPeriod("weekly", today);
  return { kind: "weekly", start: p?.start ?? today, end: p?.end ?? today, format: "pdf", sections: [...SECTIONS] };
}

export function validateReport(f: ReportForm, today: string): ReportErrors {
  const e: ReportErrors = {};
  if (!/^\d{4}-\d{2}-\d{2}$/.test(f.start)) e.start = "reports.err.start";
  if (!/^\d{4}-\d{2}-\d{2}$/.test(f.end)) e.end = "reports.err.end";
  if (!e.start && !e.end) {
    const dias = (Date.parse(f.end) - Date.parse(f.start)) / 86_400_000;
    if (dias < 0) e.end = "reports.err.order";
    else if (dias >= MAX_DAYS) e.end = "reports.err.long";
    else if (f.end > today) e.end = "reports.err.future";
  }
  if (f.sections.length === 0) e.sections = "reports.err.sections";
  return e;
}

/** Cuerpo de la solicitud; con todas las secciones se omite el campo, como acepta el contrato. */
export function toRequest(f: ReportForm): ReportCreate {
  const todas = f.sections.length === SECTIONS.length;
  return {
    kind: f.kind,
    period_start: f.start,
    period_end: f.end,
    format: f.format,
    ...(todas ? {} : { sections: f.sections }),
  };
}
