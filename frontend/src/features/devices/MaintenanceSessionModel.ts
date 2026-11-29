// Reglas de la sesión de mantenimiento (FE-62, ADR-0025, SPEC-030 §2.3): lista cerrada de órdenes, cuenta regresiva,
// errores del servidor y del nodo en español claro. Ninguna orden admite texto libre: solo opciones cerradas.
import { ApiError, ProblemError } from "../../api/http";
import type { Key } from "../../i18n";
import type {
  CommandState,
  DiagnosticType,
  MaintenanceCommandRequest,
  MaintenanceSession,
} from "./MaintenanceSessionApi";

export type ParamKind = "service" | "logs" | "sensor";
export interface CommandSpec {
  type: DiagnosticType;
  group: "read" | "act";
  params?: ParamKind;
  /** Interrumpe el nodo y pide confirmación antes de enviarse. */
  confirm?: boolean;
}

/** Lista cerrada de la sesión, en el orden en que conviene revisar un nodo (§2.3). */
export const COMMANDS: readonly CommandSpec[] = [
  { type: "diag_system_status", group: "read" },
  { type: "diag_service_status", group: "read", params: "service" },
  { type: "diag_network", group: "read" },
  { type: "diag_queue_status", group: "read" },
  { type: "diag_tail_logs", group: "read", params: "logs" },
  { type: "diag_sensor_read", group: "read", params: "sensor" },
  { type: "diag_clock", group: "read" },
  { type: "sync_time", group: "act" },
  { type: "flush_queue", group: "act" },
  { type: "restart_service", group: "act", confirm: true },
];

const COMMAND_KEY: Record<DiagnosticType, Key> = {
  diag_system_status: "maint.cmd.system",
  diag_service_status: "maint.cmd.service",
  diag_network: "maint.cmd.network",
  diag_queue_status: "maint.cmd.queue",
  diag_tail_logs: "maint.cmd.logs",
  diag_sensor_read: "maint.cmd.sensor",
  diag_clock: "maint.cmd.clock",
  restart_service: "maint.cmd.restart",
  sync_time: "maint.cmd.sync",
  flush_queue: "maint.cmd.flush",
};
export const commandKey = (type: string): Key => COMMAND_KEY[type as DiagnosticType] ?? "maint.cmd.unknown";
export const commandHintKey = (type: DiagnosticType) => `${COMMAND_KEY[type]}.hint` as Key;

export const SERVICES = ["node", "agent", "time_sync", "broker_client"] as const;
export type Service = (typeof SERVICES)[number];
export const SERVICE_KEY: Record<Service, Key> = {
  node: "maint.service.node",
  agent: "maint.service.agent",
  time_sync: "maint.service.time",
  broker_client: "maint.service.messaging",
};
export const LEVELS = ["warning", "error"] as const;
export const LINE_OPTIONS = [20, 50, 100] as const;

export interface ParamValues {
  service: Service;
  level: (typeof LEVELS)[number];
  lines: number;
  variable: string;
}
export const DEFAULT_PARAMS: ParamValues = { service: "agent", level: "warning", lines: 20, variable: "" };

/** Cuerpo exacto que admite el contrato para cada tipo; nunca agrega campos fuera de su esquema (R9). */
export function requestOf(spec: CommandSpec, p: ParamValues): MaintenanceCommandRequest | null {
  if (spec.params === "service") return { type: "diag_service_status", params: { service: p.service } };
  if (spec.params === "logs")
    return { type: "diag_tail_logs", params: { service: p.service, lines: p.lines, level: p.level } };
  if (spec.params === "sensor")
    return p.variable ? { type: "diag_sensor_read", params: { variable: p.variable } } : null;
  return { type: spec.type } as MaintenanceCommandRequest;
}

/** La cámara y la ocupación no son lecturas ambientales: no se ofrecen (INV-07). */
export const isEnvironmental = (code: string) => !/occupancy|people|count|camera|vision/.test(code);

/** Segundos que le quedan a una sesión abierta (nunca negativos). */
export const secondsLeft = (s: Pick<MaintenanceSession, "expires_at">, now: number) =>
  Math.max(0, Math.floor((new Date(s.expires_at).getTime() - now) / 1000));

/** Cuenta regresiva «mm:ss» con cifras tabulares. */
export function formatCountdown(seconds: number): string {
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
}

/** Sesión que se puede usar: abierta según el servidor y con tiempo según el reloj del navegador. */
export const isLive = (s: MaintenanceSession, now: number) => s.state === "open" && secondsLeft(s, now) > 0;

const OPEN_ERRORS: Record<string, Key> = {
  session_already_open: "maint.err.alreadyOpen",
  node_retired: "maint.err.retired",
  node_unassigned: "maint.err.unassigned",
};
const RUN_ERRORS: Record<string, Key> = {
  node_offline: "maint.err.offline",
  session_expired: "maint.err.sessionOver",
  session_closed: "maint.err.sessionOver",
  session_not_open: "maint.err.sessionOver",
};

/** Mensaje del rechazo del servidor al abrir, cerrar o enviar (RFC 9457 con `code`). */
export function errorKey(e: unknown, action: "open" | "run" | "close"): Key {
  const code = e instanceof ProblemError ? (e.problem.code ?? "") : "";
  const status = e instanceof ApiError ? e.status : 0;
  if (action === "open" && OPEN_ERRORS[code]) return OPEN_ERRORS[code];
  if (RUN_ERRORS[code]) return RUN_ERRORS[code];
  if (status === 409) return action === "open" ? "maint.err.alreadyOpen" : "maint.err.sessionOver";
  if (status === 422) return "maint.err.limit";
  if (status === 400) return "maint.err.invalid";
  if (status === 429) return "maint.err.busy";
  return "maint.err.server";
}

const FAIL_KEY: Record<string, Key> = {
  session_invalid: "maint.fail.session",
  wrong_target: "maint.fail.target",
  unsupported: "maint.fail.unsupported",
  unsupported_command: "maint.fail.unsupported",
  busy: "maint.fail.busy",
  invalid_params: "maint.fail.invalid",
};
/** Explicación del fallo del nodo según el código de su acuse; los códigos nunca se muestran. */
export function failureKey(state: CommandState, code: string | null): Key {
  if (state === "expired") return "maint.fail.expired";
  return FAIL_KEY[code ?? ""] ?? "maint.fail.other";
}

export const STATE_TONE: Record<CommandState, "nodata" | "accent" | "ok" | "critical" | "warn"> = {
  created: "nodata",
  sent: "accent",
  received: "accent",
  executing: "accent",
  succeeded: "ok",
  failed: "critical",
  expired: "warn",
};
