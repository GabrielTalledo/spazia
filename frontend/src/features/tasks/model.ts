// Modelo de las tareas programadas (FE-118, SD-09, DLT-017): tipos por rol, frecuencia en lenguaje llano ⇄ expresión del
// contrato, texto legible de la programación y validación del formulario. Sin red ni React, para probarlo aislado.
import { t, type Key } from "../../i18n";
import type { BadgeTone } from "../../components/ui/Badge";
import type { RunStatus, ScheduledTask, TaskKind } from "./api";
import { formatDate, formatWallTime } from "../../lib/datetime";

/** Tipos que el operador puede programar en sus espacios (DLT-017); el administrador agrega los de plataforma. */
export const OPERATOR_KINDS: readonly TaskKind[] = ["report", "bulletin", "notice", "command"];
export const ADMIN_KINDS: readonly TaskKind[] = [
  ...OPERATOR_KINDS,
  "maintenance_plan",
  "recalc",
  "purge",
  "dump",
  "partition_maintenance",
  "cert_expiry",
  "daily_ops_report",
];
/** Tipos que solo existen con alcance global. */
export const GLOBAL_ONLY: readonly TaskKind[] = [
  "purge",
  "dump",
  "partition_maintenance",
  "cert_expiry",
  "daily_ops_report",
];
/** Tipos que pertenecen siempre a un espacio. */
export const SPACE_ONLY: readonly TaskKind[] = ["report", "bulletin"];

export const KIND_LABEL: Record<TaskKind, Key> = {
  report: "tasks.kind.report",
  bulletin: "tasks.kind.bulletin",
  notice: "tasks.kind.notice",
  command: "tasks.kind.command",
  maintenance_plan: "tasks.kind.maintenance_plan", // permitido-termino: clave de catálogo
  recalc: "tasks.kind.recalc",
  purge: "tasks.kind.purge",
  dump: "tasks.kind.dump",
  cert_expiry: "tasks.kind.cert_expiry", // permitido-termino: clave de catálogo
  partition_maintenance: "tasks.kind.partition_maintenance", // permitido-termino: clave de catálogo
  daily_ops_report: "tasks.kind.daily_ops_report", // permitido-termino: clave de catálogo
  waitlist_offers: "tasks.kind.waitlist_offers",
  no_show_release: "tasks.kind.no_show_release",
  reservation_series: "tasks.kind.reservation_series",
  newsletter: "tasks.kind.newsletter",
  telegram_poll: "tasks.kind.telegram_poll",
  anomaly_scan: "tasks.kind.anomaly_scan",
  work_item_escalation: "tasks.kind.work_item_escalation",
};

export const RUN_LABEL: Record<RunStatus, { key: Key; tone: BadgeTone }> = {
  running: { key: "tasks.run.running", tone: "accent" },
  succeeded: { key: "tasks.run.succeeded", tone: "ok" },
  failed: { key: "tasks.run.failed", tone: "critical" },
  skipped: { key: "tasks.run.skipped", tone: "nodata" },
};

export type Frequency = "once" | "daily" | "weekly" | "monthly";
export interface Schedule {
  freq: Frequency;
  /** HH:MM en hora de Lima. */
  time: string;
  /** 0 = domingo … 6 = sábado. */
  weekday: number;
  /** 1 a 28, para que todos los meses lo tengan. */
  monthday: number;
  /** AAAA-MM-DD, solo para una sola vez. */
  date: string;
}

export const WEEKDAYS: readonly Key[] = [
  "tasks.day.0",
  "tasks.day.1",
  "tasks.day.2",
  "tasks.day.3",
  "tasks.day.4",
  "tasks.day.5",
  "tasks.day.6",
];

export const DEFAULT_SCHEDULE: Schedule = { freq: "daily", time: "08:00", weekday: 1, monthday: 1, date: "" };
export const ZONE = "America/Lima";
/** Lima no tiene horario de verano: el desfase es fijo. */
const LIMA_OFFSET = "-05:00";

const hm = (time: string): [number, number] | null => {
  const m = /^(\d{2}):(\d{2})$/.exec(time);
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  return h < 24 && min < 60 ? [h, min] : null;
};

/** Cuerpo de programación del contrato: exactamente uno de `cron_expr` y `run_at` (SD-09). */
export function toCadence(s: Schedule): { cron_expr: string | null; run_at: string | null } {
  const [h, m] = hm(s.time) ?? [0, 0];
  if (s.freq === "once") return { cron_expr: null, run_at: `${s.date}T${s.time}:00${LIMA_OFFSET}` };
  const cron = {
    daily: `${m} ${h} * * *`,
    weekly: `${m} ${h} * * ${s.weekday}`,
    monthly: `${m} ${h} ${s.monthday} * *`,
  }[s.freq];
  return { cron_expr: cron, run_at: null };
}

const pad = (n: number) => String(n).padStart(2, "0");
const MACROS: Record<string, string> = {
  "@daily": "0 0 * * *",
  "@midnight": "0 0 * * *",
  "@weekly": "0 0 * * 0",
  "@monthly": "0 0 1 * *",
};

/** Lee una expresión sencilla (diaria, semanal o mensual); `null` si es una programación a medida. */
export function fromCron(expr: string): Schedule | null {
  const campos = (MACROS[expr.trim()] ?? expr).trim().split(/\s+/);
  if (campos.length !== 5) return null;
  const [m, h, dia, mes, sem] = campos;
  if (!/^\d+$/.test(m) || !/^\d+$/.test(h) || mes !== "*") return null;
  const time = `${pad(Number(h))}:${pad(Number(m))}`;
  if (!hm(time)) return null;
  const base = { ...DEFAULT_SCHEDULE, time };
  if (dia === "*" && sem === "*") return { ...base, freq: "daily" };
  if (dia === "*" && /^[0-7]$/.test(sem)) return { ...base, freq: "weekly", weekday: Number(sem) % 7 };
  if (/^\d{1,2}$/.test(dia) && sem === "*" && Number(dia) >= 1 && Number(dia) <= 28)
    return { ...base, freq: "monthly", monthday: Number(dia) };
  return null;
}

const LIMA_PARTS = new Intl.DateTimeFormat("sv-SE", {
  timeZone: ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  hourCycle: "h23",
});

/** Fecha y hora de Lima de un instante, en el formato de los campos del formulario. */
export function limaFields(iso: string): { date: string; time: string } {
  const [date, time] = LIMA_PARTS.format(new Date(iso)).split(" ");
  return { date, time };
}

/** Programación de una tarea para el formulario; `null` si es a medida (se conserva sin editarla). */
export function scheduleOf(task: Pick<ScheduledTask, "cron_expr" | "run_at">): Schedule | null {
  if (task.run_at) return { ...DEFAULT_SCHEDULE, freq: "once", ...limaFields(task.run_at) };
  return task.cron_expr ? fromCron(task.cron_expr) : null;
}

/** Frase de la programación: «Cada lunes a las 08:00», «Una vez, el 01/12/2026 a las 08:00» o «A medida». */
export function describeSchedule(task: Pick<ScheduledTask, "cron_expr" | "run_at">): string {
  const s = scheduleOf(task);
  if (!s) return t("tasks.when.custom");
  const time = formatWallTime(s.time);
  if (s.freq === "once") return t("tasks.when.once", { date: formatDate(s.date), time });
  if (s.freq === "daily") return t("tasks.when.daily", { time });
  if (s.freq === "weekly") return t("tasks.when.weekly", { time, day: t(WEEKDAYS[s.weekday]) });
  return t("tasks.when.monthly", { time, day: s.monthday });
}

export interface TaskForm {
  kind: TaskKind;
  title: string;
  /** `""` = toda la plataforma. */
  spaceId: string;
  schedule: Schedule;
  /** Programación a medida que se conserva; solo se envía si la persona la reemplaza. */
  keepCadence: boolean;
  enabled: boolean;
  report: { period: "daily" | "weekly" | "monthly"; format: "pdf" | "xlsx" | "csv" };
  /** Aviso en borrador que se publicará (solo tipo aviso); `""` = sin elegir. */
  noticeId: string;
}

export type TaskErrors = Partial<Record<"title" | "space" | "date" | "time" | "notice", Key>>;

export function validateTask(f: TaskForm, spaceNeeded: boolean, now = new Date()): TaskErrors {
  const e: TaskErrors = {};
  const title = f.title.trim();
  if (title.length < 1 || title.length > 80) e.title = "tasks.err.title";
  if (spaceNeeded && !f.spaceId) e.space = "tasks.err.space";
  if (f.kind === "notice" && !f.noticeId) e.notice = "tasks.err.notice";
  if (f.keepCadence) return e;
  if (!hm(f.schedule.time)) e.time = "tasks.err.time";
  if (f.schedule.freq === "once") {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(f.schedule.date)) e.date = "tasks.err.date";
    else if (!e.time && Date.parse(`${f.schedule.date}T${f.schedule.time}:00${LIMA_OFFSET}`) <= now.getTime())
      e.date = "tasks.err.past";
  }
  return e;
}

/** Los informes llevan formato y periodo; los avisos, cuál publicar; el resto no tiene parámetros que elegir. */
export function paramsOf(f: TaskForm, previos: Record<string, unknown> = {}): Record<string, unknown> {
  if (f.kind === "report") return { ...previos, period: f.report.period, format: f.report.format };
  if (f.kind === "notice") return { ...previos, notice_id: f.noticeId };
  return previos;
}

export function kindsFor(role: "operator" | "admin"): readonly TaskKind[] {
  return role === "admin" ? ADMIN_KINDS : OPERATOR_KINDS;
}

/** ¿El tipo exige elegir un espacio? Los de plataforma no; los de informe siempre; el resto, solo para el operador. */
export function needsSpace(kind: TaskKind, role: "operator" | "admin"): boolean {
  if (GLOBAL_ONLY.includes(kind)) return false;
  return SPACE_ONLY.includes(kind) || role === "operator";
}
