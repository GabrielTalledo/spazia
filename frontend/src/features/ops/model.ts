// Lógica pura de la vista de salud: tono y texto de cada SLO, alarma y copia, cifras y reglas del ensayo (CP-30, RNF-08).
// Nada de lo que devuelve el servidor se muestra tal cual si es un identificador: se traduce al catálogo.
import type { BadgeTone } from "../../components/ui/Badge";
import { t, type Key } from "../../i18n";
import type { BackupArtifact, BackupDrill, BackupDrillWrite, HealthAlarm, SloStatus } from "./api";

/** Tolerancias del ensayo de restauración (RNF-08): recuperar en 30 min o menos y perder 5 min de datos o menos. */
export const RTO_MAX_SECONDS = 1800;
export const RPO_MAX_SECONDS = 300;

const nf = (max: number) => new Intl.NumberFormat("es-PE", { maximumFractionDigits: max });
const dt = new Intl.DateTimeFormat("es-PE", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });

export const num = (n: number, max = 1) => nf(max).format(n);
export const dateTime = (iso: string | null | undefined) => (iso ? dt.format(new Date(iso)) : null);

/** Duración legible: «45 s», «12 min» o «1 h 5 min». */
export function duration(seconds: number | null | undefined): string | null {
  if (seconds === null || seconds === undefined) return null;
  if (seconds < 60) return `${num(seconds, 0)} s`;
  const min = Math.round(seconds / 60);
  return min < 60 ? `${min} min` : `${Math.floor(min / 60)} h${min % 60 ? ` ${min % 60} min` : ""}`;
}

export function bytes(n: number | null | undefined): string | null {
  if (n === null || n === undefined) return null;
  const unidades = ["B", "KB", "MB", "GB"];
  let v = n;
  let i = 0;
  while (v >= 1024 && i < unidades.length - 1) {
    v /= 1024;
    i += 1;
  }
  return `${num(v, v < 10 && i > 0 ? 1 : 0)} ${unidades[i]}`;
}

export const SLO_NAME: Record<string, Key> = {
  "RNF-01": "ops.slo.ingest",
  "RNF-08": "ops.slo.availability",
};

export const sloTone = (met: boolean | null): BadgeTone => (met === null ? "nodata" : met ? "ok" : "critical");
export const sloVerdict = (met: boolean | null): Key =>
  met === null ? "ops.slo.noData" : met ? "ops.slo.met" : "ops.slo.missed";

/** Cifra del SLO con su unidad; la razón se muestra como porcentaje. */
export function sloValue(s: SloStatus): string | null {
  if (s.value === null) return null;
  if (s.unit === "ratio") return `${num(s.value * 100, 2)} %`;
  return s.unit ? `${num(s.value, 2)} ${s.unit}` : num(s.value, 2);
}

/**
 * Meta del servidor («p95 <= 5 s», «sonda >= 99.5 %») dicha en palabras: ninguna sigla de medición llega a la interfaz.
 * Una forma desconocida conserva solo el límite con su signo (≤, ≥).
 */
export function sloTarget(s: SloStatus): string {
  const m = /^\s*(\S+)\s*(<=|>=)\s*(.+?)\s*$/.exec(s.target);
  if (!m) return t("ops.slo.target", { target: s.target.replace("<=", "≤").replace(">=", "≥") });
  const [, metric, op, limit] = m as unknown as [string, string, string, string];
  if (metric.toLowerCase() === "p95" && op === "<=") return t("ops.slo.target.p95", { limit });
  if (metric.toLowerCase() === "sonda" && op === ">=") return t("ops.slo.target.probe", { limit });
  return t(op === "<=" ? "ops.slo.target.atMost" : "ops.slo.target.atLeast", { limit });
}

/** Alarmas conocidas por el sufijo de su nombre; una desconocida lleva un nombre genérico, nunca el técnico. */
const ALARM: [string, Key][] = [
  ["backup-failure", "ops.alarm.backup"],
  ["ingest-oldest-age", "ops.alarm.ingestAge"],
  ["ingest-dlq-not-empty", "ops.alarm.ingestFailed"],
  ["iot-inbound", "ops.alarm.inbound"],
  ["probe-silence", "ops.alarm.probeSilence"],
  ["window-too-long", "ops.alarm.window"],
  ["probe-unhealthy", "ops.alarm.probe"],
  ["cpu-credit-balance", "ops.alarm.cpu"],
];
export const alarmKey = (name: string): Key => ALARM.find(([suf]) => name.endsWith(suf))?.[1] ?? "ops.alarm.other";

const ALARM_STATE: Record<HealthAlarm["state"], { key: Key; tone: BadgeTone }> = {
  ok: { key: "ops.alarm.ok", tone: "ok" },
  alarm: { key: "ops.alarm.firing", tone: "critical" },
  insufficient_data: { key: "ops.alarm.noData", tone: "nodata" },
};
export const alarmState = (s: HealthAlarm["state"]) => ALARM_STATE[s];

/** Primero lo que suena, luego lo que no tiene dato, al final lo sano. */
export const sortAlarms = (a: HealthAlarm[]) => {
  const peso = { alarm: 0, insufficient_data: 1, ok: 2 } as const;
  return [...a].sort((x, y) => peso[x.state] - peso[y.state]);
};

const ARTIFACT: Record<BackupArtifact["status"], { key: Key; tone: BadgeTone }> = {
  ok: { key: "ops.backup.ok", tone: "ok" },
  late: { key: "ops.backup.late", tone: "warn" },
  failed: { key: "ops.backup.failed", tone: "critical" },
  missing: { key: "ops.backup.missing", tone: "nodata" },
};
export const artifactState = (a: BackupArtifact) => ARTIFACT[a.status];

export const PROBE: Record<"ok" | "failing" | "unknown", { key: Key; tone: BadgeTone }> = {
  ok: { key: "ops.probe.ok", tone: "ok" },
  failing: { key: "ops.probe.failing", tone: "critical" },
  unknown: { key: "ops.probe.unknown", tone: "nodata" },
};

export const OUTCOME: Record<BackupDrill["outcome"], { key: Key; tone: BadgeTone }> = {
  running: { key: "ops.drill.running", tone: "accent" },
  passed: { key: "ops.drill.passed", tone: "ok" },
  failed: { key: "ops.drill.failed", tone: "critical" },
};

export const SOURCE: Record<BackupDrill["source_kind"], Key> = {
  pitr: "ops.drill.source.pitr",
  logical_dump: "ops.drill.source.dump",
  snapshot: "ops.drill.source.snapshot",
};

/** Cuánto del margen consume una medida (1 = justo en el límite). */
export const budgetUse = (seconds: number | null, max: number) =>
  seconds === null ? null : Math.min(1.5, seconds / max);

export interface DrillDraft {
  source: BackupDrill["source_kind"];
  target: string;
  startedAt: string;
  outcome: BackupDrill["outcome"];
  finishedAt: string;
  rtoMin: string;
  rpoMin: string;
  notes: string;
}
export type DrillErrors = Partial<Record<keyof DrillDraft, Key>>;

const minutes = (v: string) => (v.trim() === "" ? null : Number(v.replace(",", ".")));

/** Valida lo mismo que el servidor (400 y 422) para avisar en línea antes de enviar. */
export function validateDrill(d: DrillDraft): DrillErrors {
  const e: DrillErrors = {};
  if (!d.target.trim()) e.target = "ops.form.err.target";
  if (!d.startedAt) e.startedAt = "ops.form.err.started";
  if (d.outcome !== "running" && !d.finishedAt) e.finishedAt = "ops.form.err.finished";
  if (d.startedAt && d.finishedAt && new Date(d.finishedAt) < new Date(d.startedAt))
    e.finishedAt = "ops.form.err.order";
  const rto = minutes(d.rtoMin);
  const rpo = minutes(d.rpoMin);
  const aprobado = d.outcome === "passed";
  if ((rto !== null && !(rto >= 0)) || (aprobado && (rto === null || rto * 60 > RTO_MAX_SECONDS)))
    e.rtoMin = "ops.form.err.rto";
  if ((rpo !== null && !(rpo >= 0)) || (aprobado && (rpo === null || rpo * 60 > RPO_MAX_SECONDS)))
    e.rpoMin = "ops.form.err.rpo";
  return e;
}

export function toWrite(d: DrillDraft): BackupDrillWrite {
  const rto = minutes(d.rtoMin);
  const rpo = minutes(d.rpoMin);
  return {
    source_kind: d.source,
    target_label: d.target.trim(),
    started_at: new Date(d.startedAt).toISOString(),
    outcome: d.outcome,
    ...(d.outcome !== "running" && d.finishedAt ? { finished_at: new Date(d.finishedAt).toISOString() } : {}),
    ...(rto !== null ? { rto_seconds: Math.round(rto * 60) } : {}),
    ...(rpo !== null ? { rpo_seconds: Math.round(rpo * 60) } : {}),
    ...(d.notes.trim() ? { notes: d.notes.trim() } : {}),
  };
}

/** Valor para un campo de fecha y hora local (sin zona). */
export const localInput = (iso: string | null | undefined) => {
  if (!iso) return "";
  const d = new Date(iso);
  const p = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
};

export function draftOf(d?: BackupDrill): DrillDraft {
  return {
    source: d?.source_kind ?? "logical_dump",
    target: d?.target_label ?? "",
    startedAt: localInput(d?.started_at ?? new Date().toISOString()),
    outcome: d?.outcome ?? "running",
    finishedAt: localInput(d?.finished_at),
    rtoMin:
      d?.rto_seconds !== null && d?.rto_seconds !== undefined ? String(Math.round((d.rto_seconds / 60) * 10) / 10) : "",
    rpoMin:
      d?.rpo_seconds !== null && d?.rpo_seconds !== undefined ? String(Math.round((d.rpo_seconds / 60) * 10) / 10) : "",
    notes: d?.notes ?? "",
  };
}
