// QA nube F2: revisión visual de foto (FE-105), QR (FE-41), multi-espacio (FE-98) y operador asignado (FE-43/44) con sesiones SD-11.
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = "https://d1g2zzruwt6jg.cloudfront.net";
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption", "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const b = await chromium.launch();
async function pagina(rol, w = 390) {
  const ctx = await b.newContext({ viewport: { width: w, height: 800 }, locale: "es-PE" }); const t = sess(rol);
  await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
  await ctx.addInitScript(() => localStorage.setItem("spazia.session", "1"));
  const p = await ctx.newPage(); p.errs = []; p.on("console", (m) => m.type() === "error" && p.errs.push(m.text().slice(0, 150))); p.on("pageerror", (e) => p.errs.push(String(e).slice(0, 150))); return p;
}
const out = {};
for (const rol of ["user", "admin", "operator"]) {
  const p = await pagina(rol);
  for (const ruta of ["/map", "/panel", "/ops/alerts", "/admin/spaces"]) {
    if (rol === "user" && ruta.startsWith("/admin")) continue;
    await p.goto(BASE + ruta, { waitUntil: "load" }); await p.waitForTimeout(3500);
    const r = await p.evaluate(() => ({
      imgs: [...document.images].map((i) => ({ ok: i.complete && i.naturalWidth > 0, src: i.src.replace(/\?.*/, "").slice(-40), alt: i.alt })).slice(0, 6),
      qr: document.querySelectorAll("svg[aria-label*='QR' i], img[alt*='QR' i], canvas, [data-testid*='qr' i]").length,
      checks: document.querySelectorAll("input[type=checkbox], [role=checkbox], [role=switch]").length,
      h: [...document.querySelectorAll("h1,h2,h3")].map((h) => h.textContent.trim()).slice(0, 8),
      btn: [...document.querySelectorAll("button")].map((x) => x.innerText.trim()).filter(Boolean).slice(0, 14),
      so: document.documentElement.scrollWidth > document.documentElement.clientWidth }));
    out[`${rol}${ruta}`] = { ...r, errs: p.errs.length }; console.log(rol, ruta, JSON.stringify(r).slice(0, 700), "errs", p.errs.length);
    if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/b_${rol}${ruta.replace(/\//g, "_")}.png` });
  }
}
await b.close();
