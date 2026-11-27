// LOTE-F3-08: vistas por rol a 1366 y 390 px con sesion SD-11: LCP, CLS, INP (Event Timing tras interacciones), desbordes, errores de consola, captura.
// Uso (desde la raiz con frontend/node_modules): SHOTS=dir node tools/measure/f2-cloud/ui_f3.mjs out.json   (sin imprimir sesiones)
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption", "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const V = { user: ["/panel", "/bookings", "/notices"], operator: ["/panel", "/ops/alerts", "/ops/reports", "/ops/tasks", "/ops/logs", "/ops/stats", "/ops/comms", "/ops/detection", "/ops/devices"],
  admin: ["/panel", "/admin/audit", "/admin/backup", "/admin/costs", "/admin/models", "/admin/ai", "/admin/api", "/admin/nodes", "/admin/users", "/admin/spaces"] };
const res = []; const b = await chromium.launch();
for (const [rol, rutas] of Object.entries(V)) for (const w of [1366, 390]) {
  const t = sess(rol);
  for (const ruta of rutas) {
    const ctx = await b.newContext({ viewport: { width: w, height: w === 390 ? 800 : 900 }, locale: "es-PE" });
    await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
    await ctx.addInitScript(() => { localStorage.setItem("spazia.session", "1"); window.__lcp = 0; window.__cls = 0; window.__inp = 0;
      new PerformanceObserver((l) => { for (const e of l.getEntries()) window.__lcp = e.startTime; }).observe({ type: "largest-contentful-paint", buffered: true });
      new PerformanceObserver((l) => { for (const e of l.getEntries()) if (!e.hadRecentInput) window.__cls += e.value; }).observe({ type: "layout-shift", buffered: true });
      new PerformanceObserver((l) => { for (const e of l.getEntries()) if (e.interactionId) window.__inp = Math.max(window.__inp, e.duration); }).observe({ type: "event", durationThreshold: 16, buffered: true }); });
    let cierres = 0; // diagnostico 401: el cierre de sesion borra la fila (RNF-13); se bloquea y cuenta para no invalidar la sesion de prueba
    await ctx.route("**/api/v1/auth/sessions/current", (rt) => { if (rt.request().method() === "DELETE") { cierres++; return rt.abort(); } return rt.continue(); });
    const p = await ctx.newPage(); const errs = [], bad = [];
    p.on("console", (m) => m.type() === "error" && errs.push(m.text().slice(0, 140)));
    p.on("response", (r) => { if (r.status() >= 400 && r.url().includes("/api/")) bad.push(r.status() + " " + new URL(r.url()).pathname); });
    await p.goto(BASE + ruta, { waitUntil: "load" }); await p.waitForTimeout(3000);
    const base = await p.evaluate(() => ({ lcp: Math.round(window.__lcp), cls: Math.round(window.__cls * 1000) / 1000 }));
    for (const sel of ["[role=tab]", "button:not([disabled])"]) { const n = Math.min(await p.locator(sel).count(), 3); for (let k = 0; k < n; k++) { try { await p.locator(sel).nth(k).click({ timeout: 1500 }); await p.waitForTimeout(300); if (new URL(p.url()).pathname !== ruta) await p.goto(BASE + ruta, { waitUntil: "load" }); } catch {} } }
    await p.keyboard.press("Tab"); await p.keyboard.press("Tab"); await p.waitForTimeout(500);
    const i = await p.evaluate(() => ({ path: location.pathname, inp: Math.round(window.__inp), over: document.documentElement.scrollWidth > document.documentElement.clientWidth, h: (document.querySelector("h1,h2") || {}).textContent }));
    const me = await ctx.request.get(BASE + "/api/v1/me", { headers: { Origin: BASE } }).then((x) => x.status()).catch(() => 0);
    const r = { rol, w, ruta, me, cierres_bloqueados: cierres, ...i, ...base, errores_consola: errs.length, err0: errs[0] || "", http_malos: [...new Set(bad)].slice(0, 4) };
    if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/${rol}_${w}${ruta.replace(/\//g, "_")}.png` });
    await ctx.close(); res.push(r); console.log(JSON.stringify(r));
  }
}
writeFileSync(process.argv[2], JSON.stringify(res, null, 1)); await b.close();
