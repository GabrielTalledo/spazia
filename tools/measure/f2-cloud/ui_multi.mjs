// FE-98: vista conjunta (space=all) y selector, por rol, a 390 y 1280 px.
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = "https://d1g2zzruwt6jg.cloudfront.net";
const sess = (rol) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "ssm", "get-parameter", "--with-decryption", "--name", `/tesis-spazia/prod/test-sessions/${rol}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1", AWS_PAGER: "" } }).toString().trim());
const b = await chromium.launch();
for (const [rol, w] of [["user", 390], ["user", 1280], ["admin", 1280], ["operator", 1280]]) {
  const ctx = await b.newContext({ viewport: { width: w, height: 900 }, locale: "es-PE" }); const t = sess(rol);
  await ctx.addCookies([{ name: "__Host-session", value: t.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: t.csrf, url: BASE, secure: true }]);
  await ctx.addInitScript(() => localStorage.setItem("spazia.session", "1"));
  const p = await ctx.newPage(); const errs = []; p.on("console", (m) => m.type() === "error" && errs.push(m.text().slice(0, 120)));
  for (const ruta of ["/panel?space=all", "/map?space=all"]) {
    await p.goto(BASE + ruta, { waitUntil: "load" }); await p.waitForTimeout(3500);
    const r = await p.evaluate(() => ({ opts: [...document.querySelectorAll("select option")].map((o) => o.textContent.trim()).slice(0, 10), nopt: document.querySelectorAll("select option").length,
      h: [...document.querySelectorAll("h1,h2,h3")].map((h) => h.textContent.trim()).slice(0, 6), links: [...document.querySelectorAll("a[href*='space=']")].length, so: document.documentElement.scrollWidth > document.documentElement.clientWidth, text: document.body.innerText.slice(0, 300).replace(/\s+/g, " ") }));
    console.log(rol, w, ruta, JSON.stringify(r).slice(0, 800), "errs", errs.length);
    if (process.env.SHOTS) await p.screenshot({ path: `${process.env.SHOTS}/m_${rol}_${w}${ruta.replace(/[\/?=]/g, "_")}.png` });
  }
  await ctx.close();
}
await b.close();
