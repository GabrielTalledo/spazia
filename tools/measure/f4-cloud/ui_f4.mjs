// LOTE-F4-08: capturas de las vistas nuevas de F4 a 1366 y 390 px (claro y oscuro) con sesión SD-11. Solo navega; no pulsa nada.
// Uso desde la raíz: SHOTS=docs/evidence/figs_f4 node tools/measure/f4-cloud/ui_f4.mjs out.json   (no imprime sesiones)
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { writeFileSync, mkdirSync } from "node:fs";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption", "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const V = { user: ["/assistant", "/notices"], operator: ["/assistant", "/ops/comms", "/ops/reports", "/ops/detection", "/ops/devices"],
  admin: ["/admin/ai", "/admin/api", "/admin/costs", "/admin/models", "/admin/nodes"] };
const SHOTS = process.env.SHOTS; mkdirSync(SHOTS, { recursive: true });
const res = []; const b = await chromium.launch();
for (const [rol, rutas] of Object.entries(V)) {
  const t = sess(rol);
  for (const [w, theme] of [[1366, "light"], [390, "light"], [1366, "dark"]]) for (const ruta of rutas) {
    const ctx = await b.newContext({ viewport: { width: w, height: w === 390 ? 800 : 900 }, locale: "es-PE", colorScheme: theme });
    await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
    await ctx.addInitScript(() => localStorage.setItem("spazia.session", "1"));
    await ctx.route("**/api/v1/auth/sessions/current", (rt) => (rt.request().method() === "DELETE" ? rt.abort() : rt.continue()));
    const p = await ctx.newPage(); const errs = [], bad = [];
    p.on("console", (m) => m.type() === "error" && errs.push(m.text().slice(0, 140)));
    p.on("response", (r) => { if (r.status() >= 400 && r.url().includes("/api/")) bad.push(r.status() + " " + new URL(r.url()).pathname); });
    await p.goto(BASE + ruta, { waitUntil: "load" }); await p.waitForTimeout(2500);
    const i = await p.evaluate(() => ({ path: location.pathname, over: document.documentElement.scrollWidth > document.documentElement.clientWidth, h: (document.querySelector("h1,h2") || {}).textContent }));
    const r = { rol, w, theme, ruta, ...i, errores_consola: errs.length, err0: errs[0] || "", http_malos: [...new Set(bad)].slice(0, 4) };
    await p.screenshot({ path: `${SHOTS}/${rol}_${w}_${theme}${ruta.replace(/\//g, "_")}.png` });
    await ctx.close(); res.push(r); console.log(JSON.stringify(r));
  }
}
writeFileSync(process.argv[2], JSON.stringify(res, null, 1)); await b.close();
