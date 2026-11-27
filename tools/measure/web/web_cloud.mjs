// X-25 y RNF-17 de laboratorio (PD-32) y CP-31 contra la CDN: por ruta y ancho mide LCP, CLS e INP con interacciones
// guionadas, desbordes horizontales, errores de consola y violaciones de axe (WCAG 2.2 A/AA).
// Uso: node tools/measure/web/web_cloud.mjs --frontend <dir con node_modules> --out <json> [--runs 5] [--routes /,/panel]
// Sesión opcional por rol: SPAZIA_SESSION_FILE_<ROL> (JSON con `session`; no se imprime) y --role <rol>.
import { createRequire } from "node:module";
import { readFileSync, writeFileSync, mkdirSync } from "node:fs";
import { dirname, join, resolve } from "node:path";

const args = Object.fromEntries(
  process.argv.slice(2).reduce((acc, v, i, all) => (v.startsWith("--") ? [...acc, [v.slice(2), all[i + 1]]] : acc), []),
);
const base = args.base ?? process.env.SPAZIA_BASE_URL ?? "https://d1g2zzruwt6jg.cloudfront.net";
const runs = Number(args.runs ?? 5);
const routes = (args.routes ?? "/,/panel").split(",");
const role = args.role ?? "anon";
const req = createRequire(join(resolve(args.frontend), "package.json"));
const { chromium } = req("@playwright/test");
const { default: AxeBuilder } = req("@axe-core/playwright");

const VIEWPORTS = [
  { name: "1366", width: 1366, height: 768, throttle: null },
  // Perfil móvil de laboratorio: CPU 4x y red tipo 4G lenta (150 ms, 1,6 Mbps / 750 kbps).
  { name: "390", width: 390, height: 844, throttle: { cpu: 4, latency: 150, down: 1.6e6 / 8, up: 750e3 / 8 } },
];

const VITALS = `
  window.__v = { lcp: 0, cls: 0, inp: 0, events: 0 };
  new PerformanceObserver(l => { for (const e of l.getEntries()) window.__v.lcp = e.startTime; }).observe({ type: "largest-contentful-paint", buffered: true });
  new PerformanceObserver(l => { for (const e of l.getEntries()) if (!e.hadRecentInput) window.__v.cls += e.value; }).observe({ type: "layout-shift", buffered: true });
  new PerformanceObserver(l => { for (const e of l.getEntries()) if (e.interactionId) { window.__v.events++; window.__v.inp = Math.max(window.__v.inp, e.duration); } }).observe({ type: "event", buffered: true, durationThreshold: 16 });
`;

function p75(xs) {
  const s = [...xs].sort((a, b) => a - b);
  return s[Math.min(s.length - 1, Math.ceil(0.75 * s.length) - 1)];
}

const browser = await chromium.launch();
const out = { base, role, runs, ts: new Date().toISOString(), results: [] };
let cookie = null;
if (role !== "anon") {
  const f = process.env[`SPAZIA_SESSION_FILE_${role.toUpperCase()}`];
  cookie = JSON.parse(readFileSync(f, "utf8")).session;
}
for (const vp of VIEWPORTS) {
  for (const route of routes) {
    const samples = [];
    let a11y = null;
    for (let k = 0; k < runs; k++) {
      const ctx = await browser.newContext({ viewport: { width: vp.width, height: vp.height }, locale: "es-PE" });
      if (cookie) {
        await ctx.addCookies([{ name: "__Host-session", value: cookie, url: base, secure: true, httpOnly: true, sameSite: "Lax" }]);
      }
      const page = await ctx.newPage();
      const consoleErrors = [];
      page.on("console", (m) => m.type() === "error" && consoleErrors.push(m.text().slice(0, 160)));
      page.on("pageerror", (e) => consoleErrors.push(String(e).slice(0, 160)));
      if (vp.throttle) {
        const cdp = await ctx.newCDPSession(page);
        await cdp.send("Emulation.setCPUThrottlingRate", { rate: vp.throttle.cpu });
        await cdp.send("Network.enable");
        await cdp.send("Network.emulateNetworkConditions", {
          offline: false, latency: vp.throttle.latency, downloadThroughput: vp.throttle.down, uploadThroughput: vp.throttle.up,
        });
      }
      await page.addInitScript(VITALS);
      const resp = await page.goto(base + route, { waitUntil: "load", timeout: 60000 });
      await page.waitForTimeout(3000);
      for (let t = 0; t < 4; t++) {
        await page.keyboard.press("Tab");
        await page.waitForTimeout(150);
      }
      await page.waitForTimeout(800);
      const v = await page.evaluate("window.__v");
      const overflow = await page.evaluate(() => {
        const W = document.documentElement.clientWidth;
        const bad = [...document.querySelectorAll("body *")].filter((el) => {
          const r = el.getBoundingClientRect();
          return r.width > 0 && r.right > W + 1 && getComputedStyle(el).position !== "fixed";
        });
        return { scroll: document.documentElement.scrollWidth > W, elements: bad.length };
      });
      if (k === 0) {
        const res = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa"]).analyze();
        a11y = res.violations.map((x) => ({ id: x.id, impact: x.impact, nodes: x.nodes.length }));
      }
      samples.push({ status: resp?.status(), final: new URL(page.url()).pathname, ...v, overflow, consoleErrors });
      await ctx.close();
    }
    const r = {
      viewport: vp.name, route, final: samples[0].final, status: samples[0].status,
      lcp_p75_ms: Math.round(p75(samples.map((s) => s.lcp))),
      cls_p75: Number(p75(samples.map((s) => s.cls)).toFixed(4)),
      inp_p75_ms: Math.round(p75(samples.map((s) => s.inp))),
      interactions: samples.map((s) => s.events),
      overflow_runs: samples.filter((s) => s.overflow.scroll || s.overflow.elements).length,
      console_errors: [...new Set(samples.flatMap((s) => s.consoleErrors))],
      axe: a11y, samples,
    };
    out.results.push(r);
    console.log(
      `${vp.name} ${route}→${r.final} LCP p75 ${r.lcp_p75_ms} ms · CLS ${r.cls_p75} · INP ${r.inp_p75_ms} ms · desbordes ${r.overflow_runs}/${runs} · consola ${r.console_errors.length} · axe ${a11y.length} (${a11y.map((x) => x.id + ":" + x.impact).join(",")})`,
    );
  }
}
await browser.close();
mkdirSync(dirname(resolve(args.out)), { recursive: true });
writeFileSync(args.out, JSON.stringify(out, null, 1));
