// qa-05: defecto 5 de qa-03. Abre /assistant como user y operator (sesión SD-11) y registra las peticiones a /api con 4xx/5xx
// y las rutas con un segmento vacío («//»). Solo navega; no pulsa nada. Uso desde la raíz: node tools/measure/f4-cloud/ui_assistant_requests.mjs out.json
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { writeFileSync } from "node:fs";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption", "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const out = [];
const b = await chromium.launch();
for (const rol of ["user", "operator"]) {
  const t = sess(rol);
  const ctx = await b.newContext({ viewport: { width: 1366, height: 900 } });
  const host = new URL(BASE).hostname;
  await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
  await ctx.addInitScript(() => localStorage.setItem("spazia.session", "1"));
  void host;
  const page = await ctx.newPage();
  const bad = [], empty = [], consoleErr = [];
  page.on("response", (r) => { const u = new URL(r.url()); if (u.pathname.startsWith("/api/")) { if (r.status() >= 400) bad.push(`${r.status()} ${u.pathname}`); if (u.pathname.includes("//")) empty.push(u.pathname); } });
  page.on("console", (m) => { if (m.type() === "error") consoleErr.push(m.text().slice(0, 120)); });
  await page.goto(BASE + "/assistant", { waitUntil: "networkidle", timeout: 60000 }).catch((e) => consoleErr.push("goto " + e.message.slice(0, 80)));
  await page.waitForTimeout(3000);
  out.push({ rol, url_final: new URL(page.url()).pathname, api_4xx_5xx: bad, rutas_con_segmento_vacio: empty, errores_consola: consoleErr.length });
  await ctx.close();
}
await b.close();
writeFileSync(process.argv[2], JSON.stringify(out, null, 1));
console.log(JSON.stringify(out));
