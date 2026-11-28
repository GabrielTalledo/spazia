// AUD2-05: CLS de vistas a 390 px en prod con sesión SD-11 (sin imprimir sesiones). Uso: node ui_cls.mjs OUT.json [n]
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const N = Number(process.argv[3] || 3);
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption",
  "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"],
  { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const browser = await chromium.launch(); const res = [];
for (const [rol, ruta] of [["admin", "/admin/backup"], ["admin", "/ops/devices"]]) for (let i = 0; i < N; i++) {
  const ctx = await browser.newContext({ viewport: { width: 390, height: 800 }, locale: "es-PE" });
  const t = sess(rol);
  await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
  await ctx.addInitScript(() => window.localStorage.setItem("spazia.session", "1"));
  const p = await ctx.newPage();
  await p.addInitScript(() => { window.__cls = 0; new PerformanceObserver((l) => { for (const e of l.getEntries()) if (!e.hadRecentInput) window.__cls += e.value; }).observe({ type: "layout-shift", buffered: true }); });
  await p.goto(BASE + ruta, { waitUntil: "load" }); await p.waitForTimeout(5000);
  const r = await p.evaluate(() => ({ url: location.pathname, cls: Math.round(window.__cls * 1000) / 1000, h: [...document.querySelectorAll("h1,h2")].map((h) => h.textContent.trim()).slice(0, 2) }));
  res.push({ rol, ruta, i, ...r }); console.log(JSON.stringify({ rol, ruta, i, ...r })); await ctx.close();
}
writeFileSync(process.argv[2], JSON.stringify(res, null, 1)); await browser.close();
