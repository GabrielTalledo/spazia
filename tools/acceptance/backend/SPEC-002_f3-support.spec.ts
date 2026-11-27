// Soporte de los escenarios protegidos de F3 (contrato OpenAPI 1.6.0, SPEC-002 R13). No es un escenario: lo importan los *.spec.ts.
// Reutiliza SPEC-006_ingest-support.spec.ts (núcleo real, cola SQS emulada, sesiones sembradas) y añade:
//   · `f3Skip()`: motivo para omitir con claridad cuando el entorno no tiene la base de la Compose, el emulador de SQS o el JDK 21;
//   · mensajes del nodo (lecturas de varias variables, cruce de umbral) tal como los deja la regla de IoT Core;
//   · fechas civiles de Lima (UTC−5 sin horario de verano), lector mínimo de CSV y de XLSX sin dependencias.
// Entorno: el de SPEC-006_ingest-support (Compose local migrada, SPAZIA_DB_*, SPAZIA_APP_PASSWORD, SPAZIA_OWNER_PASSWORD,
// SPAZIA_SQS_ENDPOINT, JAVA_HOME del JDK 21). Ejecutar con --test-concurrency=1.
import { inflateRawSync } from "node:zlib";
import { run, SQS, iso, uuidv7, api, send, waitFor, count, type Site, type Core, type Actor } from "./SPEC-006_ingest-support.spec.ts";

const env = process.env;

/** Devuelve el motivo de omisión, o false si el entorno está listo para levantar el núcleo. */
export async function f3Skip(): Promise<string | false> {
  if (!env.JAVA_HOME) return "entorno sin JAVA_HOME (JDK 21): no se puede levantar el núcleo";
  try {
    const r = run("SELECT 1;");
    if (r.status !== 0) return `la base de la Compose no responde (${r.err.split("\n")[0].slice(0, 120)})`;
  } catch (e) {
    return `la base de la Compose no responde (${(e as Error).message.slice(0, 120)})`;
  }
  try {
    const ctl = AbortSignal.timeout(3000);
    await fetch(SQS, { method: "POST", signal: ctl, headers: { "content-type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ Action: "ListQueues", Version: "2012-11-05" }) });
  } catch {
    return `el emulador de SQS no responde en ${SQS}`;
  }
  return false;
}

// ---------- fechas civiles de Lima ----------
const LIMA_OFFSET_MS = 5 * 3600_000;
/** Instante UTC de las 00:00 de Lima del día de hoy menos `daysAgo`. */
export function limaMidnight(daysAgo = 0, nowMs = Date.now()): number {
  const l = new Date(nowMs - LIMA_OFFSET_MS);
  return Date.UTC(l.getUTCFullYear(), l.getUTCMonth(), l.getUTCDate() - daysAgo) + LIMA_OFFSET_MS;
}
/** Fecha civil de Lima (AAAA-MM-DD) de un instante. */
export const limaDate = (ms: number) => new Date(ms - LIMA_OFFSET_MS).toISOString().slice(0, 10);
/** Hora local de Lima «HH:MM» de un instante. */
export const limaHHMM = (ms: number) => new Date(ms - LIMA_OFFSET_MS).toISOString().slice(11, 16);
/** Hora local de Lima (0–23) de un instante. */
export const limaHour = (ms: number) => new Date(ms - LIMA_OFFSET_MS).getUTCHours();

// ---------- mensajes del nodo ----------
export type MinuteValues = Record<string, number | null>;
/** readings.v1 con varias variables por minuto (min = max = media, n = 6); null = sin dato. */
export function multiReadings(s: Site, minutes: [number, MinuteValues][], opts: { reason?: "periodic" | "backfill"; msgId?: string; traceparent?: string } = {}) {
  const now = Date.now();
  const st = (v: number | null) => (v === null ? { mean: null, min: null, max: null, n: 0 } : { mean: v, min: v, max: v, n: 6 });
  return {
    v: 1, msg_id: opts.msgId ?? uuidv7(now), sent_at: iso(now), config_version: 1, reason: opts.reason ?? "backfill",
    ...(opts.traceparent ? { traceparent: opts.traceparent } : {}),
    readings: minutes.map(([ts, vals]) => ({ ts: iso(ts), values: Object.fromEntries(Object.entries(vals).map(([k, v]) => [k, st(v)])) })),
    node_id: s.nodeId, kind: "readings", received_at: now,
  };
}
/** event.v1 threshold_crossed en vivo: el cruce ocurrió hace 10 s. */
export function crossingMsg(s: Site, value: number, threshold: number, variable = "temperature", direction: "above" | "below" = "above") {
  const now = Date.now();
  const at = iso(now - 10_000);
  return {
    v: 1, msg_id: uuidv7(now), sent_at: iso(now), config_version: 1, reason: "on_change", code: "threshold_crossed", ts: at,
    detail: { variable, value, threshold, direction, reading_ts: at },
    node_id: s.nodeId, kind: "event", received_at: now,
  };
}
/** traceparent W3C válido y aleatorio. */
export function newTraceparent(): string {
  const hex = (n: number) => Array.from({ length: n }, () => Math.floor(Math.random() * 16).toString(16)).join("");
  return `00-${hex(32)}-${hex(16)}-01`;
}

// ---------- archivos exportados ----------
/** CSV con comillas RFC 4180; separador «,» o «;» detectado en la cabecera. */
export function parseCsv(text: string): string[][] {
  const t = text.replace(/^﻿/, "");
  const sep = (t.split(/\r?\n/, 1)[0].match(/;/g)?.length ?? 0) > (t.split(/\r?\n/, 1)[0].match(/,/g)?.length ?? 0) ? ";" : ",";
  const rows: string[][] = [];
  let row: string[] = [], cell = "", q = false;
  for (let i = 0; i < t.length; i++) {
    const c = t[i];
    if (q) {
      if (c === '"' && t[i + 1] === '"') { cell += '"'; i++; } else if (c === '"') q = false; else cell += c;
    } else if (c === '"') q = true;
    else if (c === sep) { row.push(cell); cell = ""; }
    else if (c === "\n" || c === "\r") {
      if (c === "\r" && t[i + 1] === "\n") i++;
      row.push(cell); rows.push(row); row = []; cell = "";
    } else cell += c;
  }
  if (cell !== "" || row.length) { row.push(cell); rows.push(row); }
  return rows.filter((r) => r.some((x) => x.trim() !== ""));
}

/** Entradas de un ZIP (XLSX) por nombre, descomprimidas. */
export function unzip(buf: Buffer): Map<string, Buffer> {
  const out = new Map<string, Buffer>();
  let eocd = -1;
  for (let i = buf.length - 22; i >= 0; i--) if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) throw new Error("no es un ZIP");
  let p = buf.readUInt32LE(eocd + 16);
  const n = buf.readUInt16LE(eocd + 10);
  for (let k = 0; k < n; k++) {
    const method = buf.readUInt16LE(p + 10), csize = buf.readUInt32LE(p + 20);
    const nl = buf.readUInt16LE(p + 28), xl = buf.readUInt16LE(p + 30), cl = buf.readUInt16LE(p + 32), lho = buf.readUInt32LE(p + 42);
    const name = buf.toString("utf8", p + 46, p + 46 + nl);
    const start = lho + 30 + buf.readUInt16LE(lho + 26) + buf.readUInt16LE(lho + 28);
    const data = buf.subarray(start, start + csize);
    out.set(name, method === 0 ? Buffer.from(data) : inflateRawSync(data));
    p += 46 + nl + xl + cl;
  }
  return out;
}
/** Filas de la primera hoja de un XLSX como texto (resuelve cadenas compartidas). */
export function xlsxRows(buf: Buffer): string[][] {
  const z = unzip(buf);
  const shared = [...(z.get("xl/sharedStrings.xml")?.toString("utf8") ?? "").matchAll(/<si>([\s\S]*?)<\/si>/g)]
    .map((m) => [...m[1].matchAll(/<t[^>]*>([\s\S]*?)<\/t>/g)].map((t) => t[1]).join(""));
  const sheetName = [...z.keys()].filter((k) => /^xl\/worksheets\/sheet\d+\.xml$/.test(k)).sort()[0];
  if (!sheetName) throw new Error("XLSX sin hojas");
  const xml = z.get(sheetName)!.toString("utf8");
  return [...xml.matchAll(/<row[^>]*>([\s\S]*?)<\/row>/g)].map((r) =>
    [...r[1].matchAll(/<c([^>]*?)(?:\/>|>([\s\S]*?)<\/c>)/g)].map((c) => {
      const attrs = c[1] ?? "", inner = c[2] ?? "";
      const v = inner.match(/<v>([\s\S]*?)<\/v>/)?.[1] ?? inner.match(/<t[^>]*>([\s\S]*?)<\/t>/)?.[1] ?? "";
      return /t="s"/.test(attrs) ? shared[Number(v)] ?? "" : v;
    }));
}
/** Números presentes en una tabla de texto (acepta coma decimal). */
export const numbersIn = (rows: string[][]) =>
  rows.flat().map((x) => x.trim().replace(/^(-?\d+),(\d+)$/, "$1.$2")).filter((x) => /^-?\d+(\.\d+)?(e-?\d+)?$/i.test(x)).map(Number);

// ---------- alertas y avisos (DLT-015) ----------
/** Regla de alerta por umbral alto de temperatura, sin retención; la crea quien administra el espacio. */
export async function alertRule(core: Core, s: Site, who: Actor, opts: { severity?: "low" | "medium" | "high"; escalationMinutes?: number } = {}): Promise<string> {
  const r = await api(core, "POST", `/api/v1/spaces/${s.spaceId}/alert-rules`, who, {
    source: "variable", variable: "temperature", operator: "above", threshold_high: 30, hold_seconds: 0, hysteresis: 0.5,
    severity: opts.severity ?? "high", escalation_minutes: opts.escalationMinutes ?? 30, enabled: true,
  });
  if (r.status !== 201 && r.status !== 200) throw new Error(`regla de alerta -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
  return r.body.alert_rule_id;
}
/** Regla de destinatarios del espacio (etapa, canal, rol o persona, horario silencioso). */
export async function recipientRule(core: Core, s: Site, who: Actor, body: Record<string, unknown>): Promise<void> {
  const r = await api(core, "POST", `/api/v1/spaces/${s.spaceId}/recipient-rules`, who, { min_severity: "low", enabled: true, quiet_enabled: false, ...body });
  if (r.status !== 201 && r.status !== 200) throw new Error(`regla de destinatarios -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
}
/** Consentimiento de correo y canal preferido de una persona. */
export async function emailConsent(core: Core, who: Actor, preferred: "email" | "platform" = "email"): Promise<void> {
  const r = await api(core, "PUT", "/api/v1/me/notification-settings", who, { preferred_channel: preferred, consent: { channel: "email", granted: true, notice_version: "1" } });
  if (r.status >= 300) throw new Error(`preferencias de aviso -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
}
/** Envía un cruce en vivo y espera la alerta abierta; devuelve su id. */
export async function fireAlert(core: Core, queueUrl: string, s: Site, who: Actor, value = 33.5): Promise<string> {
  await send(queueUrl, [crossingMsg(s, value, 30)]);
  const items = await waitFor("alerta abierta", async () => (await api(core, "GET", `/api/v1/spaces/${s.spaceId}/alerts`, who)).body?.items ?? [],
    (xs: any[]) => xs.some((a) => a.state === "open"), 60_000, 1000);
  return items.find((a: any) => a.state === "open").alert_id;
}
/** Filas de aviso de una alerta (lectura directa de la tabla, como evidencia del orden y del estado de envío). */
export const noticeCount = (alertId: string, where = "true") => count(`SELECT count(*) FROM notification WHERE alert_id='${alertId}' AND ${where}`);
