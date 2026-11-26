// SPEC-006 R35/R36 · Soporte común de los escenarios del emulador y del alta (LOTE-F1-08). Escenario protegido: lo mantiene `qa`.
// Aporta el lanzador del emulador (línea de mando e interfaz), la lectura de sus salidas y la espera; sin requisitos propios.
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { readFileSync, existsSync, readdirSync } from "node:fs";
import { delimiter, join } from "node:path";

export const ROOT = join(import.meta.dirname, "..", "..", "..");
export const EDGE = join(ROOT, "edge");
export const PY = process.env.PYTHON ?? "python";
export const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
export const procEnv = (extra: Record<string, string> = {}) => ({
  ...process.env, PYTHONPATH: [EDGE, process.env.PYTHONPATH].filter(Boolean).join(delimiter), PYTHONUTF8: "1", ...extra,
});

export type Msg = { topic: string; payload: any };
export const kindOf = (m: Msg) => m.topic.split("/").pop()!;
export const epoch = (iso: string) => Date.parse(iso);

/** Ejecuta `python -m spazia_node.emulator <args>` y espera su fin. */
export function runEmu(args: string[], timeoutMs = 120_000) {
  const t0 = Date.now();
  const r = spawnSync(PY, ["-X", "utf8", "-m", "spazia_node.emulator", ...args], { cwd: EDGE, env: procEnv(), encoding: "utf-8", timeout: timeoutMs });
  return { rc: r.status, out: (r.stdout ?? "") + (r.stderr ?? ""), ms: Date.now() - t0 };
}

/** Mensajes de un nodo en el archivo de salida del emulador (`emu-node-NN.jsonl`, uno por nodo, base 1). */
export function readNode(out: string, n: number): Msg[] {
  const f = join(out, `emu-node-${String(n).padStart(2, "0")}.jsonl`);
  if (!existsSync(f)) return [];
  return readFileSync(f, "utf-8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
}
export const files = (out: string) => (existsSync(out) ? readdirSync(out).filter((f) => f.endsWith(".jsonl")).sort() : []);

/** Entradas de readings: (ts, values, mensaje). */
export function minutes(msgs: Msg[]) {
  return msgs.filter((m) => kindOf(m) === "readings").flatMap((m) =>
    m.payload.readings.map((e: any) => ({ ts: epoch(e.ts), values: e.values as Record<string, { n: number; mean: number | null }>, msg: m.payload })));
}
export const meanOf = (xs: number[]) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : NaN);
export const tempMean = (msgs: Msg[], v = "temperature") =>
  meanOf(minutes(msgs).map((e) => e.values[v]?.mean).filter((x): x is number => typeof x === "number"));
export const countMean = (msgs: Msg[]) =>
  meanOf(msgs.filter((m) => kindOf(m) === "occupancy").flatMap((m) => m.payload.counts.map((c: any) => c.count)).filter((x: unknown): x is number => typeof x === "number"));

export type Ui = { base: string; token: string; stop(): void; log(): string };
/** Lanza la interfaz y devuelve su URL con el token de la línea impresa al arrancar. */
export async function startUi(args: string[]): Promise<Ui> {
  const p: ChildProcess = spawn(PY, ["-X", "utf8", "-m", "spazia_node.emulator", "--ui", ...args], { cwd: EDGE, env: procEnv() });
  let log = "";
  p.stdout!.on("data", (d) => (log += d)); p.stderr!.on("data", (d) => (log += d));
  const t0 = Date.now();
  let m: RegExpMatchArray | null = null;
  while (Date.now() - t0 < 25_000 && !(m = log.match(/(https?:\/\/[^\s?]+?)\/?\?token=([A-Za-z0-9_-]+)/))) {
    if (p.exitCode !== null) break;
    await sleep(200);
  }
  if (!m) { p.kill(); throw new Error(`la interfaz no imprimió su URL con token:\n${log.slice(-600)}`); }
  return { base: m[1], token: m[2], log: () => log, stop: () => { p.kill(); } };
}
export async function call(ui: Ui, method: string, path: string, body?: unknown, token: string | null = ui.token) {
  const r = await fetch(ui.base + path, {
    method, headers: { "content-type": "application/json", ...(token ? { "x-emulator-token": token } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await r.text();
  let json: any = null; try { json = JSON.parse(text); } catch { /* texto */ }
  return { status: r.status, json, text };
}
export async function waitUntil<T>(what: string, fn: () => Promise<T> | T, ok: (v: T) => boolean, timeoutMs: number, everyMs = 500): Promise<T> {
  const t0 = Date.now(); let last: T;
  for (;;) {
    last = await fn();
    if (ok(last)) return last;
    if (Date.now() - t0 > timeoutMs) throw new Error(`tiempo agotado esperando ${what}; último: ${JSON.stringify(last)?.slice(0, 300)}`);
    await sleep(everyMs);
  }
}
