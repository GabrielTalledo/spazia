// Resultado estructurado de una orden de diagnóstico (SPEC-030 R11, diagnostic-result.v1): cada tipo se muestra como
// pares rótulo-valor con cifras tabulares; nunca se vuelca el contenido crudo, y los avisos del nodo llegan ya enmascarados.
import { t, type Key } from "../../i18n";
import { formatNumber, variableName } from "../../routes/panel/lib/format";
import { formatTime } from "./model";
import { SERVICE_KEY, type Service } from "./MaintenanceSessionModel";
import type { MaintenanceCommand } from "./MaintenanceSessionApi";

type Data = Record<string, unknown>;
type Row = [Key, string];

const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : null);
const text = (v: unknown) => (typeof v === "string" && v ? v : null);
const or = (v: string | null) => v ?? t("maint.noValue");
const unit = (key: Key, v: unknown, digits = 1) => {
  const n = num(v);
  return n === null ? t("maint.noValue") : t(key, { n: formatNumber(n, digits) });
};
const when = (v: unknown) => (text(v) ? formatTime(v as string) : t("maint.noValue"));

/** Duración legible desde segundos: «2 d 4 h», «3 h 12 min», «8 min» o «40 s». */
export function formatDuration(v: unknown): string {
  const s = num(v);
  if (s === null) return t("maint.noValue");
  if (s >= 86_400) return t("maint.unit.days", { d: Math.floor(s / 86_400), h: Math.floor((s % 86_400) / 3600) });
  if (s >= 3600) return t("maint.unit.hours", { h: Math.floor(s / 3600), m: Math.floor((s % 3600) / 60) });
  if (s >= 60) return t("maint.unit.minutes", { m: Math.floor(s / 60) });
  return t("maint.unit.seconds", { s: Math.floor(s) });
}

const pick = <T extends string>(v: unknown, map: Record<T, Key>, fallback: Key) => t(map[v as T] ?? fallback);
const SVC_STATE = {
  active: "maint.svc.active",
  inactive: "maint.svc.inactive",
  failed: "maint.svc.failed",
  restarting: "maint.svc.restarting",
} as Record<string, Key>;
const LINK = { wifi: "maint.link.wifi", ethernet: "maint.link.ethernet", cellular: "maint.link.cellular" } as Record<
  string,
  Key
>;
const QUALITY = {
  ok: "maint.q.ok",
  suspect: "maint.q.suspect",
  fault: "maint.q.fault",
  unavailable: "maint.q.unavailable",
} as Record<string, Key>;
const SOURCE = { ntp: "maint.src.ntp", rtc: "maint.src.rtc", none: "maint.src.none" } as Record<string, Key>;

function latency(v: unknown): string {
  const tries = Array.isArray(v) ? v : [];
  if (!tries.length) return t("maint.noValue");
  return (
    tries.map((x) => (num(x) === null ? t("maint.res.noReply") : formatNumber(num(x) as number, 0))).join(" · ") + " ms"
  );
}

/** Filas del resultado según su tipo; un tipo desconocido no muestra datos. */
const ROWS: Record<string, (d: Data) => Row[]> = {
  diag_system_status: (d) => [
    ["maint.res.uptime", formatDuration(d.uptime_s)],
    ["maint.res.load", num(d.load_1m) === null ? t("maint.noValue") : formatNumber(num(d.load_1m) as number, 2)],
    ["maint.res.memory", unit("maint.unit.percent", d.memory_used_pct, 0)],
    ["maint.res.disk", unit("maint.unit.percent", d.disk_used_pct, 0)],
    ["maint.res.cpu", unit("maint.unit.celsius", d.cpu_temp_c)],
    ["maint.res.agent", or(text(d.agent_version))],
    ["maint.res.model", text(d.model_version)?.split("@")[1] ?? t("maint.res.noModel")],
  ],
  diag_service_status: (d) => [
    ["maint.res.service", t(SERVICE_KEY[d.service as Service] ?? "maint.noValue")],
    ["maint.res.serviceState", pick(d.state, SVC_STATE, "maint.svc.unknown")],
    ["maint.res.since", formatDuration(d.since_s)],
    ["maint.res.restarts", or(num(d.restarts_24h)?.toString() ?? null)],
  ],
  diag_network: (d) => [
    ["maint.res.link", pick(d.link_type, LINK, "maint.link.unknown")],
    ["maint.res.signal", unit("maint.unit.dbm", d.signal_dbm, 0)],
    ["maint.res.latency", latency(d.broker_latency_ms)],
    [
      "maint.res.bytes",
      num(d.bytes_last_hour) === null
        ? t("maint.noValue")
        : unit("maint.unit.kb", (num(d.bytes_last_hour) as number) / 1024),
    ],
  ],
  diag_queue_status: (d) => [
    ["maint.res.queued", or(num(d.queued)?.toString() ?? null)],
    ["maint.res.oldest", text(d.oldest_at) ? when(d.oldest_at) : t("maint.res.nothing")],
    ["maint.res.lastSent", when(d.last_sent_ok_at)],
  ],
  diag_sensor_read: (d) => [
    ["maint.res.variable", variableName(String(d.variable ?? ""))],
    ["maint.res.value", num(d.value) === null ? t("maint.noValue") : formatNumber(num(d.value) as number)],
    ["maint.res.quality", pick(d.quality, QUALITY, "maint.q.unavailable")],
    ["maint.res.readAt", when(d.read_at)],
  ],
  diag_clock: (d) => [
    ["maint.res.offset", unit("maint.unit.ms", d.offset_ms, 0)],
    ["maint.res.source", pick(d.source, SOURCE, "maint.src.none")],
    ["maint.res.lastSync", when(d.last_sync_at)],
  ],
};

export function resultRows(type: string, d: Data): Row[] {
  return ROWS[type]?.(d) ?? [];
}

const LEVEL_KEY: Record<string, Key> = {
  warning: "maint.level.oneWarning",
  error: "maint.level.oneError",
  critical: "maint.level.critical",
};
const LEVEL_TONE: Record<string, string> = {
  warning: "text-warn-fg",
  error: "text-critical-fg",
  critical: "text-critical-fg",
};

function LogLines({ lines }: { lines: unknown }) {
  const list = (Array.isArray(lines) ? lines : []) as { ts?: string; level?: string; message?: string }[];
  if (!list.length) return <p className="text-sm text-fg-2">{t("maint.res.noLogs")}</p>;
  return (
    <ol aria-label={t("maint.res.logs")} className="max-h-56 overflow-y-auto rounded-inner bg-sunken p-2 text-xs">
      {list.map((l, i) => (
        <li key={i} className="grid grid-cols-[auto_auto_1fr] gap-2 py-0.5">
          <span className="num text-fg-2">{l.ts ? formatTime(l.ts) : "—"}</span>
          <span className={LEVEL_TONE[l.level ?? ""] ?? "text-fg-2"}>
            {t(LEVEL_KEY[l.level ?? ""] ?? "maint.noValue")}
          </span>
          <span className="min-w-0 font-mono break-words text-fg">{l.message}</span>
        </li>
      ))}
    </ol>
  );
}

export function CommandResult({ command }: { command: MaintenanceCommand }) {
  const result = command.result;
  if (!result) return <p className="text-sm text-ok-fg">{t("maint.done")}</p>;
  const data = (result.data ?? {}) as Data;
  const rows = resultRows(command.type, data);
  return (
    <div className="flex flex-col gap-1.5">
      {command.type === "diag_tail_logs" ? <LogLines lines={data.lines} /> : null}
      {rows.length ? (
        <dl className="grid grid-cols-[minmax(0,auto)_1fr] gap-x-3 gap-y-0.5 text-sm @md:grid-cols-[minmax(0,auto)_1fr_minmax(0,auto)_1fr]">
          {rows.map(([label, value]) => (
            <div key={label} className="contents">
              <dt className="text-fg-2">{t(label)}</dt>
              <dd className="num min-w-0 truncate text-fg">{value}</dd>
            </div>
          ))}
        </dl>
      ) : null}
      {result.truncated ? <p className="text-xs text-warn-fg">{t("maint.truncated")}</p> : null}
    </div>
  );
}
