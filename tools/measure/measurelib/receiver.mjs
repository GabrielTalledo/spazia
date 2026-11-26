// Receptor del navegador de PV-01 (decisión 4 de LOTE-F1-11): Chromium sin interfaz con Playwright, sesión `user`.
// Abre /api/v1/stream en el contexto del sitio, anota performance.timeOrigin + performance.now() por cada `state` y
// muestrea cada 5 s la edad de cada variable mostrada. Ninguna ruta del producto existe solo para medir.
// Uso: node receiver.mjs --base URL --out archivo.jsonl --seconds N     (cookie en SPAZIA_USER_COOKIE, nunca impresa)
import { createRequire } from "node:module";
import { createWriteStream } from "node:fs";
import { resolve, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const require = createRequire(resolve(here, "../../../frontend/package.json"));
const { chromium } = require("playwright");

const arg = (k, d) => { const i = process.argv.indexOf(`--${k}`); return i > 0 ? process.argv[i + 1] : d; };
const base = arg("base", "http://127.0.0.1:8080");
const outFile = arg("out", "browser.jsonl");
const seconds = Number(arg("seconds", "60"));
const sampleMs = Number(arg("sample-ms", "5000"));
const cookie = process.env.SPAZIA_USER_COOKIE ?? "";

const out = createWriteStream(outFile);
const browser = await chromium.launch({ headless: true });
const ctx = await browser.newContext({ extraHTTPHeaders: cookie ? { cookie } : {} });
const page = await ctx.newPage();
await page.goto(`${base}/api/v1/health`).catch(() => {});
await page.exposeFunction("__rec", (line) => out.write(line + "\n"));
await page.evaluate(({ sampleMs }) => {
  const now = () => performance.timeOrigin + performance.now();
  const last = new Map(); // space_id -> variables del último state
  const es = new EventSource("/api/v1/stream");
  es.addEventListener("state", (e) => {
    const d = JSON.parse(e.data);
    last.set(d.space_id, d.variables);
    window.__rec(JSON.stringify({ type: "state", t_ms: now(), id: e.lastEventId, space_id: d.space_id,
      version: d.version, vars: d.variables.map((v) => ({ code: v.code, ts: v.ts, null: v.value === null })) }));
  });
  es.addEventListener("resync", (e) => window.__rec(JSON.stringify({ type: "resync", t_ms: now(), data: e.data })));
  es.onerror = () => window.__rec(JSON.stringify({ type: "error", t_ms: now() }));
  es.onopen = () => window.__rec(JSON.stringify({ type: "open", t_ms: now() }));
  setInterval(() => {
    const t = now();
    for (const [space, vars] of last) for (const v of vars) {
      if (v.value === null) continue; // «sin dato» no tiene edad (INV-03)
      window.__rec(JSON.stringify({ type: "age", t_ms: t, space_id: space, code: v.code, ts: v.ts, age_s: (t - Date.parse(v.ts)) / 1000 }));
    }
  }, sampleMs);
}, { sampleMs });
await new Promise((r) => setTimeout(r, seconds * 1000));
await browser.close();
out.end();
