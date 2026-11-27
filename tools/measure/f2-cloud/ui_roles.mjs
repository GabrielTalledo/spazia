// QA nube F2: recorre las vistas construidas con la sesión SD-11 de cada rol a 390 px (sin imprimir sesiones).
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const axe = require("axe-core");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const OUT = process.argv[2];
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption",
  "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"],
  { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const VISTAS = { user: ["/panel", "/map", "/bookings", "/profile"], operator: ["/panel", "/map", "/bookings", "/ops/alerts", "/ops/devices", "/profile"],
  admin: ["/panel", "/map", "/bookings", "/ops/alerts", "/ops/devices", "/admin/users", "/admin/spaces", "/profile"] };
const VET = /simulad|sint[eé]tic|\bmock\b|\bprueba\b|undefined|\bnull\b|NaN/i;
const UUID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
const res = [];
const browser = await chromium.launch();
async function visita(rol, ruta, ctxOpts) {
  const ctx = await browser.newContext({ viewport: { width: 390, height: 800 }, locale: "es-PE", bypassCSP: !!process.env.AXE });
  if (rol) {
    const t = sess(rol);
    await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true },
      { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
    await ctx.addInitScript(() => window.localStorage.setItem("spazia.session", "1"));
  }
  const p = await ctx.newPage();
  const errs = [], bad = [];
  p.on("console", (m) => { if (m.type() === "error") errs.push(m.text().slice(0, 160)); });
  p.on("pageerror", (e) => errs.push("pageerror " + String(e).slice(0, 160)));
  p.on("response", (r) => { if (r.status() >= 400 && r.url().includes("/api/")) bad.push(r.status() + " " + new URL(r.url()).pathname); });
  await p.addInitScript(() => { window.__lcp = 0; window.__cls = 0; new PerformanceObserver((l) => { for (const e of l.getEntries()) if (!e.hadRecentInput) window.__cls += e.value; }).observe({ type: "layout-shift", buffered: true }); new PerformanceObserver((l) => { for (const e of l.getEntries()) window.__lcp = e.startTime; }).observe({ type: "largest-contentful-paint", buffered: true }); });
  await p.goto(BASE + ruta, { waitUntil: "load" });
  await p.waitForTimeout(3500);
  const info = await p.evaluate(() => ({ url: location.pathname, lcp: Math.round(window.__lcp), cls: Math.round(window.__cls * 1000) / 1000, sw: document.documentElement.scrollWidth, cw: document.documentElement.clientWidth,
    text: document.body.innerText, h1: [...document.querySelectorAll("h1,h2")].map((h) => h.textContent.trim()).slice(0, 3) }));
  if (process.env.AXE) await p.addScriptTag({ content: axe.source });
  const ax = !process.env.AXE ? [] : await p.evaluate(async () => { const r = await axe.run(document, { runOnly: ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa", "best-practice"] }); return r.violations.map((v) => v.id + ":" + v.impact + ":" + v.nodes.length); });
  const mal = (info.text.match(VET) || [])[0], uu = (info.text.match(UUID) || [])[0];
  const r = { rol: rol || "anon", ruta, final: info.url, lcp_ms: info.lcp, cls: info.cls, overflow: info.sw > info.cw, h: info.h1, errores_consola: errs.length, err0: errs[0] || "", http_malos: bad, vetado: mal ? (info.text.match(new RegExp(".{0,25}" + mal + ".{0,15}", "i")) || [""])[0].replace(/\s+/g, " ") : "", uuid_visible: !!uu, axe: ax };
  if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/${rol || "anon"}${ruta.replace(/\//g, "_")}.png`, fullPage: false });
  await ctx.close(); res.push(r); console.log(JSON.stringify(r));
}
await visita(null, "/login"); await visita(null, "/");
for (const rol of Object.keys(VISTAS)) for (const v of VISTAS[rol]) await visita(rol, v);
// ruta de admin con rol user: debe negarse
await visita("user", "/admin/spaces"); await visita("operator", "/admin/users");
writeFileSync(OUT, JSON.stringify(res, null, 1));
await browser.close();
